package com.neoapps.neolauncher.sandbox

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.aether.virtualcore.VirtualAppRecord
import com.aether.virtualcore.VirtualCore
import com.android.apksig.ApkSigner
import top.niunaijun.blackbox.core.system.pm.PairipSignatureOverride
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.zip.Adler32
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * App-side Google Pairip detection and one-tap auto-patch pipeline.
 *
 * The patch is intentionally lightweight and fully on-device:
 *  - neutralize Pairip's DEX entry points (native load, VM invoke, signature check
 *    and license check) so the app starts without Pairip's integrity runtime
 *  - keep `libpairipcore.so` in the package, but never call into it
 *  - drop stale JAR signature blocks
 *  - add a small bypass marker so the patched package is identifiable
 *  - re-sign with Aether's bundled APK signing key via Android apksig
 *
 * No Bcore low-level code is modified.
 */
object PairipImporter {
    private const val LIB_NAME = "libpairipcore.so"
    private const val KEY_ASSET = "aether_pairip_key.p8"
    private const val CERT_ASSET = "aether_pairip_cert.der"
    private const val SIGNER_ALIAS = "AetherPairip"
    private const val BYPASS_JSON = "assets/aether_pairip_bypass.json"
    private const val BYPASS_MARKER = "META-INF/AETHER_PAIRIP_BYPASS"

    private const val DEX_VMRUNNER = "Lcom/pairip/VMRunner;"
    private const val DEX_STARTUP_LAUNCHER = "Lcom/pairip/StartupLauncher;"
    private const val DEX_SIGNATURE_CHECK = "Lcom/pairip/SignatureCheck;"
    private const val DEX_LICENSE_CLIENT = "Lcom/pairip/licensecheck/LicenseClient;"
    private const val DEX_COMBINE_WORKER = "Landroidx/work/impl/workers/CombineContinuationsWorker;"
    private const val DEX_WORK_RESULT = "Landroidx/work/ListenableWorker\$Result;"
    private const val DEX_ACTIVITY = "Landroid/app/Activity;"
    private const val DEX_UNITY_ACTIVITY = "Lcom/unity3d/player/UnityPlayerActivity;"
    private const val DEX_UNITY_PLAYER = "Lcom/unity3d/player/UnityPlayerForActivityOrService;"
    private const val DEX_FRAME_LAYOUT = "Landroid/widget/FrameLayout;"
    private val PAIRIP_DEX_CLASSES = setOf(
        DEX_VMRUNNER, DEX_STARTUP_LAUNCHER, DEX_SIGNATURE_CHECK, DEX_LICENSE_CLIENT,
        DEX_COMBINE_WORKER, DEX_UNITY_ACTIVITY,
    )

    data class Scan(
        val source: File,
        val displayName: String,
        val detected: Boolean,
        val nestedApkCount: Int,
        val topLevelApkCount: Int,
        val matchedEntries: List<String>,
    )

    data class Imported(
        val record: VirtualAppRecord?,
        val detected: Boolean,
        val patched: Boolean,
        val error: String? = null,
    )

    /** Copy the shared file into our cache and scan it (including nested APKs). */
    suspend fun copyAndScan(context: Context, uri: Uri): Scan = withContext(Dispatchers.IO) {
        val dir = File(context.applicationContext.cacheDir, "pairip-import").apply { mkdirs() }
        val name = queryDisplayName(context, uri).ifBlank { "import_${System.currentTimeMillis()}.apk" }
        val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val file = File(dir, "${System.currentTimeMillis()}_$safeName")

        context.contentResolver.openInputStream(uri).use { input ->
            checkNotNull(input) { "Could not open the selected file." }
            FileOutputStream(file).use { out -> input.copyTo(out, 16 * 1024) }
        }

        val matches = ArrayList<String>()
        var nestedApkCount = 0
        var topLevelApkCount = 0
        scanArchive(file, matches, { onTopLevel ->
            if (onTopLevel) topLevelApkCount++ else nestedApkCount++
        }, depth = 0)

        Scan(
            source = file,
            displayName = safeName,
            detected = matches.isNotEmpty(),
            nestedApkCount = nestedApkCount,
            topLevelApkCount = topLevelApkCount,
            matchedEntries = matches.distinct().take(10),
        )
    }

    /** Import either untouched, or auto-patched and re-signed. */
    suspend fun import(
        context: Context,
        scan: Scan,
        autoPatch: Boolean,
        onProgress: suspend (String) -> Unit = {},
    ): Imported = withContext(Dispatchers.IO) {
        suspend fun report(text: String) = withContext(Dispatchers.Main) { onProgress(text) }

        var finalFile = scan.source
        var patched = false

        // Pairip's native integrity check compares the certificate reported by the virtual
        // PackageManager. Capture the original certificate before any patch/re-sign so the
        // virtual PM can keep reporting it after import.
        captureOriginalSignature(context, scan.source)

        if (autoPatch && scan.detected) {
            try {
                val work = File(
                    context.applicationContext.cacheDir,
                    "pairip-patch/${System.currentTimeMillis()}_${scan.source.nameWithoutExtension}",
                ).apply { mkdirs() }

                finalFile = if (scan.topLevelApkCount > 0 || !scan.source.name.endsWith(".apk", ignoreCase = true)) {
                    report("Rebuilding patched package bundle…")
                    patchBundle(context, scan.source, work) { report(it) }
                } else {
                    report("Neutralizing Pairip startup…")
                    val stripped = File(work, "stripped.apk")
                    stripPairip(scan.source, stripped) { report(it) }
                    report("Re-signing patched APK…")
                    val signed = File(work, "patched.apk")
                    signApk(context, stripped, signed)
                    signed
                }
                patched = true
            } catch (t: Throwable) {
                Log.e("PairipImporter", "Auto-patch failed", t)
                return@withContext Imported(
                    record = null,
                    detected = true,
                    patched = false,
                    error = "Auto-patch failed: ${t.message ?: t.javaClass.simpleName}",
                )
            }
        }

        report("Installing into Aether Sandbox…")
        val uri = uriForFile(context, finalFile)
        val record = runCatching { VirtualCore.importApkUri(context, uri) }.getOrNull()
        val error = if (record == null) {
            VirtualCore.getLastError().takeIf { it.isNotBlank() }
                ?: "The package could not be installed after patching."
        } else {
            null
        }
        Imported(record, scan.detected, patched && record != null, error)
    }

    private fun uriForFile(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.pairipfileprovider", file)

    /** Capture the original signing certificate before patching or re-signing. */
    private fun captureOriginalSignature(context: Context, source: File) {
        val candidates = ArrayList<File>()
        if (source.name.endsWith(".apk", ignoreCase = true)) {
            candidates.add(source)
        } else {
            val dir = File(context.applicationContext.cacheDir, "pairip-signature-scan").apply { mkdirs() }
            runCatching {
                ZipFile(source).use { zf ->
                    val entries = zf.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory || !entry.name.endsWith(".apk", ignoreCase = true)) continue
                        val temp = File(dir, "sig_${System.nanoTime()}_${File(entry.name).name.replace(Regex("[^A-Za-z0-9._-]"), "_")}")
                        zf.getInputStream(entry).use { input ->
                            FileOutputStream(temp).use { out -> input.copyTo(out, 16 * 1024) }
                        }
                        candidates.add(temp)
                    }
                }
            }
        }

        val pm = context.applicationContext.packageManager
        for (candidate in candidates) {
            val info = runCatching {
                pm.getPackageArchiveInfo(candidate.absolutePath, PackageManager.GET_SIGNATURES)
            }.getOrNull()
            val signature = info?.signatures?.firstOrNull()
            val packageName = info?.packageName
            if (signature != null && !packageName.isNullOrBlank()) {
                PairipSignatureOverride.register(packageName, signature.toByteArray())
                Log.i("PairipImporter", "Captured original signature for $packageName")
                break
            }
        }

        candidates.forEach { candidate ->
            if (candidate != source) runCatching { candidate.delete() }
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        var name: String? = null
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) name = cursor.getString(idx)
            }
        }
        return name?.takeIf { it.isNotBlank() } ?: ""
    }

    private fun scanArchive(
        file: File,
        matches: MutableList<String>,
        onApk: (Boolean) -> Unit,
        depth: Int,
    ) {
        if (depth > 2 || !file.exists() || file.length() <= 0L) return
        val zip = runCatching { ZipFile(file) }.getOrNull() ?: return
        zip.use { zf ->
            val entries = ArrayList<ZipEntry>()
            val enumeration = zf.entries()
            while (enumeration.hasMoreElements()) entries.add(enumeration.nextElement())

            for (entry in entries) {
                if (entry.isDirectory) continue
                val name = entry.name
                if (name.substringAfterLast('/').equals(LIB_NAME, ignoreCase = true)) {
                    matches.add(name)
                }
                if (name.endsWith(".apk", ignoreCase = true)) {
                    onApk(depth == 0 && !name.contains('/'))
                    if (depth < 2) {
                        val nested = File(
                            file.parentFile ?: file.absoluteFile.parentFile,
                            "scan_${System.nanoTime()}_${File(name).name.replace(Regex("[^A-Za-z0-9._-]"), "_")}",
                        )
                        runCatching {
                            zf.getInputStream(entry).use { input ->
                                FileOutputStream(nested).use { out -> input.copyTo(out, 16 * 1024) }
                            }
                            scanArchive(nested, matches, onApk, depth + 1)
                        }
                        runCatching { nested.delete() }
                    }
                }
            }
        }
    }

    private suspend fun patchBundle(
        context: Context,
        source: File,
        work: File,
        report: suspend (String) -> Unit,
    ): File {
        val output = File(work, "patched.xapk")
        report("Rebuilding XAPK/APKS bundle…")
        ZipFile(source).use { zf ->
            val entries = ArrayList<ZipEntry>()
            val enumeration = zf.entries()
            while (enumeration.hasMoreElements()) entries.add(enumeration.nextElement())

            FileOutputStream(output).use { fos ->
                val counter = CountingOutputStream(fos)
                ZipOutputStream(counter).use { zos ->
                    var index = 0
                    for (entry in entries) {
                        index++
                        if (entry.isDirectory) continue
                        val name = entry.name
                        if (isSplitSignatureBlock(name)) {
                            report("Removing split signature block ${index}/${entries.size}…")
                            continue
                        }
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            report("Patching split APK ${index}/${entries.size}…")
                            val extracted = File(work, "split_${File(name).name.replace(Regex("[^A-Za-z0-9._-]"), "_")}")
                            zf.getInputStream(entry).use { input ->
                                FileOutputStream(extracted).use { out -> input.copyTo(out, 16 * 1024) }
                            }
                            val stripped = File(work, "stripped_${extracted.name}")
                            stripPairip(extracted, stripped) { report(it) }
                            val signed = File(work, "signed_${extracted.name}")
                            signApk(context, stripped, signed)
                            addFileEntry(zos, name, signed)
                        } else {
                            copyEntry(zf, entry, zos, counter)
                        }
                    }
                    addBytes(zos, BYPASS_JSON, bypassJson(patchedBundle = true))
                    addBytes(zos, BYPASS_MARKER, "Aether Launcher: Pairip DEX entry points neutralized, split configs re-signed.\n".toByteArray())
                }
            }
        }
        return output
    }

    private suspend fun stripPairip(
        input: File,
        output: File,
        report: suspend (String) -> Unit,
    ) {
        ZipFile(input).use { zf ->
            val entries = ArrayList<ZipEntry>()
            val enumeration = zf.entries()
            while (enumeration.hasMoreElements()) entries.add(enumeration.nextElement())

            FileOutputStream(output).use { fos ->
                val counter = CountingOutputStream(fos)
                ZipOutputStream(counter).use { zos ->
                    var index = 0
                    for (entry in entries) {
                        index++
                        if (entry.isDirectory) continue
                        if (shouldDrop(entry.name)) {
                            report("Stripping Pairip entry ${index}/${entries.size}…")
                            continue
                        }
                        if (entry.name.matches(Regex("classes\\d*\\.dex"))) {
                            val bytes = zf.getInputStream(entry).use { it.readBytes() }
                            if (patchPairipDex(bytes)) {
                                report("Neutralizing Pairip bytecode in ${entry.name}…")
                                addStoredBytes(zos, entry.name, bytes, counter)
                                continue
                            }
                        }
                        copyEntry(zf, entry, zos, counter)
                    }
                    addBytes(zos, BYPASS_JSON, bypassJson(patchedBundle = false))
                    addBytes(zos, BYPASS_MARKER, "Aether Launcher: Pairip DEX entry points neutralized, APK re-signed.\n".toByteArray())
                }
            }
        }
    }

    private fun signApk(context: Context, input: File, output: File) {
        Log.i("PairipImporter", "Signing ${input.name} (${input.length()} bytes) -> ${output.name}")

        // Load raw PKCS#8 key and X.509 certificate directly. Android 12 does not
        // provide a JKS KeyStore provider, and its PKCS12 provider cannot always
        // read desktop-generated keystores, so avoid KeyStore entirely here.
        val privateKeyBytes = context.applicationContext.assets.open(KEY_ASSET).use { it.readBytes() }
        val privateKey = KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(privateKeyBytes)) as PrivateKey

        val certificateBytes = context.applicationContext.assets.open(CERT_ASSET).use { it.readBytes() }
        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certificateBytes)) as X509Certificate

        val signerConfig = ApkSigner.SignerConfig.Builder(SIGNER_ALIAS, privateKey, listOf(certificate)).build()
        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(input)
            .setOutputApk(output)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setMinSdkVersion(26)
            .build()
            .sign()
        Log.i("PairipImporter", "Signed ${output.name} (${output.length()} bytes)")
    }

    private fun copyEntry(
        zf: ZipFile,
        entry: ZipEntry,
        zos: ZipOutputStream,
        counter: CountingOutputStream,
    ) {
        val stored = entry.method == ZipEntry.STORED
        val outEntry = ZipEntry(entry.name).apply {
            method = if (stored) ZipEntry.STORED else ZipEntry.DEFLATED
            time = entry.time
            if (stored) {
                size = entry.size
                compressedSize = entry.size
                crc = entry.crc
                // Rebuild alignment padding because dropping Pairip entries shifts offsets.
                extra = alignmentExtra(counter.count, entry.name)
            } else {
                extra = entry.extra
            }
        }
        zos.putNextEntry(outEntry)
        zf.getInputStream(entry).use { it.copyTo(zos, 16 * 1024) }
        zos.closeEntry()
    }

    /**
     * ZIP alignment extra field matching Android zipalign rules: native libs are
     * page-aligned (4096), other stored entries are 4-byte aligned. The ID
     * 0xd935 is ignored by Android but preserves the padding bytes in the file.
     */
    private fun alignmentExtra(offsetBeforeLocalHeader: Long, name: String): ByteArray {
        val alignment = if (name.startsWith("lib/") && name.endsWith(".so")) 4096 else 4
        val base = offsetBeforeLocalHeader + 30 + name.toByteArray(Charsets.UTF_8).size
        var extraLen = ((alignment - (base % alignment).toInt()) % alignment)
        if (extraLen != 0 && extraLen < 4) extraLen += alignment
        if (extraLen == 0) return ByteArray(0)

        val padding = extraLen - 4
        return ByteArrayOutputStream(extraLen).apply {
            write(0x35) // 0xd935, little-endian
            write(0xd9)
            write(padding and 0xff)
            write((padding shr 8) and 0xff)
            repeat(padding) { write(0) }
        }.toByteArray()
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var count: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            count += len.toLong()
        }

        override fun flush() = delegate.flush()

        override fun close() = delegate.close()
    }

    private fun addFileEntry(zos: ZipOutputStream, name: String, file: File) {
        zos.putNextEntry(ZipEntry(name).apply { method = ZipEntry.DEFLATED })
        file.inputStream().use { it.copyTo(zos, 16 * 1024) }
        zos.closeEntry()
    }

    private fun addBytes(zos: ZipOutputStream, name: String, bytes: ByteArray) {
        zos.putNextEntry(ZipEntry(name).apply { method = ZipEntry.DEFLATED })
        zos.write(bytes)
        zos.closeEntry()
    }

    private fun bypassJson(patchedBundle: Boolean): ByteArray = (
        "{\"patched\":true,\"tool\":\"Aether Launcher\"," +
            "\"strategy\":\"neutralize-pairip-dex-and-resign\"," +
            "\"bundle\":$patchedBundle}\n"
        ).toByteArray()

    private fun addStoredBytes(
        zos: ZipOutputStream,
        name: String,
        bytes: ByteArray,
        counter: CountingOutputStream,
    ) {
        val crc = CRC32().apply { update(bytes) }.value
        zos.putNextEntry(ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = bytes.size.toLong()
            this.crc = crc
            extra = alignmentExtra(counter.count, name)
        })
        zos.write(bytes)
        zos.closeEntry()
    }

    /**
     * Patch the Pairip runtime entry points in-place inside a classes*.dex:
     *  - VMRunner.<clinit>: do not load libpairipcore.so
     *  - VMRunner.invoke: return null without executing the Pairip VM
     *  - StartupLauncher.launch: no-op
     *  - SignatureCheck.verifyIntegrity: no-op (our re-sign changes the cert)
     *  - LicenseClient.checkLicense: no-op (no Play license in the sandbox)
     *  - CombineContinuationsWorker.doWork: return a real WorkManager result
     *  - UnityPlayerActivity lifecycle methods: rebuild the real Unity lifecycle inline,
     *    because Pairip moved those bodies into its VM and left null Method fields behind
     */
    private fun patchPairipDex(bytes: ByteArray): Boolean {
        if (bytes.size < 0x70 || u4At(bytes, 0).toInt() != 0x0a786564) return false

        val stringIdsSize = u4At(bytes, 0x38).toInt()
        val stringIdsOff = u4At(bytes, 0x3c).toInt()
        val typeIdsSize = u4At(bytes, 0x40).toInt()
        val typeIdsOff = u4At(bytes, 0x44).toInt()
        val protoIdsSize = u4At(bytes, 0x48).toInt()
        val protoIdsOff = u4At(bytes, 0x4c).toInt()
        val fieldIdsSize = u4At(bytes, 0x50).toInt()
        val fieldIdsOff = u4At(bytes, 0x54).toInt()
        val methodIdsSize = u4At(bytes, 0x58).toInt()
        val methodIdsOff = u4At(bytes, 0x5c).toInt()
        val classDefsSize = u4At(bytes, 0x60).toInt()
        val classDefsOff = u4At(bytes, 0x64).toInt()
        if (stringIdsSize <= 0 || typeIdsSize <= 0 || protoIdsSize <= 0 ||
            fieldIdsSize <= 0 || methodIdsSize <= 0 || classDefsSize <= 0
        ) return false

        val stringCache = HashMap<Int, String>()
        fun dexString(idx: Int): String {
            if (idx < 0 || idx >= stringIdsSize) return ""
            stringCache[idx]?.let { return it }
            val off = u4At(bytes, stringIdsOff + idx * 4).toInt()
            if (off < 0 || off >= bytes.size) return ""
            val reader = DexReader(bytes, off)
            val len = reader.uleb().toInt()
            if (len <= 0 || reader.pos + len > bytes.size) return ""
            val value = String(bytes, reader.pos, len, Charsets.UTF_8)
            stringCache[idx] = value
            return value
        }
        fun typeDesc(idx: Int): String {
            if (idx < 0 || idx >= typeIdsSize) return ""
            return dexString(u4At(bytes, typeIdsOff + idx * 4).toInt())
        }
        fun protoSig(idx: Int): String {
            if (idx < 0 || idx >= protoIdsSize) return ""
            val proto = protoIdsOff + idx * 12
            if (proto + 12 > bytes.size) return ""
            val returnType = typeDesc(u4At(bytes, proto + 4).toInt())
            val paramsOff = u4At(bytes, proto + 8).toInt()
            if (paramsOff <= 0 || paramsOff + 4 > bytes.size) return "()$returnType"
            val count = u4At(bytes, paramsOff).toInt()
            val params = StringBuilder("(")
            for (pi in 0 until count) {
                val at = paramsOff + 4 + pi * 2
                if (at + 2 > bytes.size) break
                params.append(typeDesc(u2At(bytes, at)))
            }
            return params.append(')').append(returnType).toString()
        }

        fun findMethodIndex(owner: String, name: String, signature: String? = null): Int {
            for (mi in 0 until methodIdsSize) {
                val methodId = methodIdsOff + mi * 8
                if (methodId + 8 > bytes.size) break
                if (typeDesc(u2At(bytes, methodId)) != owner) continue
                if (dexString(u4At(bytes, methodId + 4).toInt()) != name) continue
                if (signature != null && protoSig(u2At(bytes, methodId + 2)) != signature) continue
                return mi
            }
            return -1
        }

        fun findFieldIndex(owner: String, name: String, fieldType: String): Int {
            for (fi in 0 until fieldIdsSize) {
                val fieldId = fieldIdsOff + fi * 8
                if (fieldId + 8 > bytes.size) break
                if (typeDesc(u2At(bytes, fieldId)) != owner) continue
                if (typeDesc(u2At(bytes, fieldId + 2)) != fieldType) continue
                if (dexString(u4At(bytes, fieldId + 4).toInt()) == name) return fi
            }
            return -1
        }

        fun findTypeIndex(desc: String): Int {
            for (ti in 0 until typeIdsSize) {
                val at = typeIdsOff + ti * 4
                if (at + 4 > bytes.size) break
                if (typeDesc(ti) == desc) return ti
            }
            return -1
        }

        var changed = false
        for (ci in 0 until classDefsSize) {
            val classDef = classDefsOff + ci * 32
            if (classDef + 32 > bytes.size) break
            val classDesc = typeDesc(u4At(bytes, classDef).toInt())
            if (classDesc !in PAIRIP_DEX_CLASSES) continue

            val dataOff = u4At(bytes, classDef + 24).toInt()
            if (dataOff <= 0 || dataOff >= bytes.size) continue
            val reader = DexReader(bytes, dataOff)
            val staticFieldCount = reader.uleb().toInt()
            val instanceFieldCount = reader.uleb().toInt()
            val directCount = reader.uleb().toInt()
            val virtualCount = reader.uleb().toInt()
            repeat(staticFieldCount + instanceFieldCount) { reader.uleb(); reader.uleb() }

            fun visitMethods(count: Int) {
                var methodIdx = 0
                repeat(count) {
                    methodIdx += reader.uleb().toInt()
                    reader.uleb() // access flags
                    val codeOff = reader.uleb().toInt()
                    if (codeOff <= 0 || codeOff + 16 > bytes.size) return@repeat
                    val methodId = methodIdsOff + methodIdx * 8
                    if (methodId + 8 > bytes.size) return@repeat
                    if (typeDesc(u2At(bytes, methodId)) != classDesc) return@repeat
                    val name = dexString(u4At(bytes, methodId + 4).toInt())

                    val patched = when {
                        classDesc == DEX_VMRUNNER && name == "<clinit>" -> patchDexReturnVoid(bytes, codeOff)
                        classDesc == DEX_VMRUNNER && name == "invoke" -> patchDexReturnNull(bytes, codeOff)
                        classDesc == DEX_STARTUP_LAUNCHER && name == "launch" -> patchDexReturnVoid(bytes, codeOff)
                        classDesc == DEX_SIGNATURE_CHECK && name == "verifyIntegrity" -> patchDexReturnVoid(bytes, codeOff)
                        classDesc == DEX_LICENSE_CLIENT && name == "checkLicense" -> patchDexReturnVoid(bytes, codeOff)
                        classDesc == DEX_COMBINE_WORKER && name == "doWork" ->
                            patchDexReturnResultSuccess(
                                bytes, codeOff,
                                findMethodIndex(
                                    DEX_WORK_RESULT, "success",
                                    "()${DEX_WORK_RESULT}",
                                ),
                            )
                        classDesc == DEX_UNITY_ACTIVITY && name == "onCreate" ->
                            patchUnityOnCreate(
                                bytes, codeOff,
                                findMethodIndex(DEX_ACTIVITY, "onCreate", "(Landroid/os/Bundle;)V"),
                                findMethodIndex(
                                    DEX_UNITY_PLAYER, "<init>",
                                    "(Landroid/content/Context;Lcom/unity3d/player/IUnityPlayerLifecycleEvents;)V",
                                ),
                                findMethodIndex(DEX_UNITY_PLAYER, "getFrameLayout", "()$DEX_FRAME_LAYOUT;"),
                                findMethodIndex(DEX_UNITY_ACTIVITY, "setContentView", "(Landroid/view/View;)V"),
                                findMethodIndex(DEX_FRAME_LAYOUT, "requestFocus", "()Z"),
                                findFieldIndex(DEX_UNITY_ACTIVITY, "mUnityPlayer", DEX_UNITY_PLAYER),
                                findTypeIndex(DEX_UNITY_PLAYER),
                            )
                        classDesc == DEX_UNITY_ACTIVITY && name in setOf(
                            "onDestroy", "onPause", "onResume", "onStart", "onStop",
                        ) -> patchUnityLifecycle(
                            bytes, codeOff,
                            findMethodIndex(DEX_ACTIVITY, name, "()V"),
                            findMethodIndex(DEX_UNITY_PLAYER, name, "()V"),
                            findFieldIndex(DEX_UNITY_ACTIVITY, "mUnityPlayer", DEX_UNITY_PLAYER),
                        )
                        else -> false
                    }
                    if (patched) changed = true
                }
            }
            visitMethods(directCount)
            visitMethods(virtualCount)
        }

        if (changed) refreshDexHeader(bytes)
        return changed
    }

    /** Replace the first instruction; leave the rest intact so catch handlers stay valid. */
    private fun patchDexReturnVoid(bytes: ByteArray, codeOff: Int): Boolean {
        val insnsSize = u4At(bytes, codeOff + 12).toInt()
        val start = codeOff + 16
        if (insnsSize < 2 || start + 4 > bytes.size) return false
        bytes[start] = 0x0e // return-void
        bytes[start + 1] = 0x00
        bytes[start + 2] = 0x00 // nop (the original first instruction occupied two units)
        bytes[start + 3] = 0x00
        return true
    }

    private fun patchDexReturnNull(bytes: ByteArray, codeOff: Int): Boolean {
        val insnsSize = u4At(bytes, codeOff + 12).toInt()
        val start = codeOff + 16
        if (insnsSize < 2 || start + 4 > bytes.size) return false
        bytes[start] = 0x12 // const/4 v0, #0
        bytes[start + 1] = 0x00
        bytes[start + 2] = 0x11 // return-object v0
        bytes[start + 3] = 0x00
        return true
    }

    private fun patchDexReturnResultSuccess(bytes: ByteArray, codeOff: Int, methodIdx: Int): Boolean {
        if (methodIdx < 0) return false
        val insnsSize = u4At(bytes, codeOff + 12).toInt()
        val start = codeOff + 16
        if (insnsSize < 5 || start + 10 > bytes.size) return false
        bytes[start] = 0x71 // invoke-static {}, method
        bytes[start + 1] = 0x00
        bytes[start + 2] = (methodIdx and 0xff).toByte()
        bytes[start + 3] = ((methodIdx shr 8) and 0xff).toByte()
        bytes[start + 4] = 0x00
        bytes[start + 5] = 0x00
        bytes[start + 6] = 0x0c // move-result-object v0
        bytes[start + 7] = 0x00
        bytes[start + 8] = 0x11 // return-object v0
        bytes[start + 9] = 0x00
        return true
    }

    /**
     * Rebuild UnityPlayerActivity.onCreate without Pairip's VM. The original body was moved
     * into the Pairip VM, leaving a stub that invokes a null static Method field. Recreate
     * the standard Unity activity startup directly: super.onCreate, UnityPlayer creation,
     * setContentView(mUnityPlayer.frameLayout), and initial focus.
     */
    private fun patchUnityOnCreate(
        bytes: ByteArray,
        codeOff: Int,
        superCreate: Int,
        unityPlayerCtor: Int,
        getFrameLayout: Int,
        setContentView: Int,
        requestFocus: Int,
        playerField: Int,
        playerType: Int,
    ): Boolean {
        if (superCreate < 0 || unityPlayerCtor < 0 || getFrameLayout < 0 ||
            setContentView < 0 || requestFocus < 0 || playerField < 0 || playerType < 0
        ) return false

        val units = ArrayList<Int>()
        units.addAll(dexInvoke(0x6f, intArrayOf(6, 7), superCreate))
        units.add(0x0022) // new-instance v0, UnityPlayerForActivityOrService
        units.add(playerType)
        units.addAll(dexInvoke(0x70, intArrayOf(0, 6, 6), unityPlayerCtor))
        units.add(0x005b or (((6 shl 4) or 0) shl 8)) // iput-object v0, v6, mUnityPlayer
        units.add(playerField)
        units.addAll(dexInvoke(0x6e, intArrayOf(0), getFrameLayout))
        units.add(0x000c) // move-result-object v0
        units.addAll(dexInvoke(0x6e, intArrayOf(6, 0), setContentView))
        units.addAll(dexInvoke(0x6e, intArrayOf(0), requestFocus))
        units.add(0x000e) // return-void
        return writeDexUnits(bytes, codeOff, units)
    }

    /** Forward a Unity activity lifecycle callback directly instead of through a null Method field. */
    private fun patchUnityLifecycle(
        bytes: ByteArray,
        codeOff: Int,
        superMethod: Int,
        playerMethod: Int,
        playerField: Int,
    ): Boolean {
        if (superMethod < 0 || playerMethod < 0 || playerField < 0) return false
        val units = ArrayList<Int>()
        units.addAll(dexInvoke(0x6f, intArrayOf(6), superMethod))
        units.add(0x0054 or (((6 shl 4) or 0) shl 8)) // iget-object v0, v6, mUnityPlayer
        units.add(playerField)
        units.addAll(dexInvoke(0x6e, intArrayOf(0), playerMethod))
        units.add(0x000e) // return-void
        return writeDexUnits(bytes, codeOff, units)
    }

    /** Encode a DEX format-35c invoke instruction as 16-bit code units. */
    private fun dexInvoke(opcode: Int, regs: IntArray, methodIdx: Int): List<Int> {
        if (methodIdx !in 0..0xffff) return emptyList()
        val argCount = regs.size
        val last = if (argCount == 5) regs[4] else 0
        var regWord = 0
        for (i in 0 until minOf(argCount, 4)) {
            regWord = regWord or ((regs[i] and 0xf) shl (4 * i))
        }
        return listOf(
            opcode or (((argCount shl 4) or last) shl 8),
            methodIdx,
            regWord,
        )
    }

    private fun writeDexUnits(bytes: ByteArray, codeOff: Int, units: List<Int>): Boolean {
        val insnsSize = u4At(bytes, codeOff + 12).toInt()
        val start = codeOff + 16
        if (units.isEmpty() || insnsSize < units.size || start + insnsSize * 2 > bytes.size) return false
        units.forEachIndexed { index, unit -> putU2At(bytes, start + index * 2, unit) }
        for (index in units.size until insnsSize) putU2At(bytes, start + index * 2, 0)
        return true
    }

    /** DEX checksum and signature must match the patched bytes or ART rejects the dex. */
    private fun refreshDexHeader(bytes: ByteArray) {
        val signature = MessageDigest.getInstance("SHA-1").apply { update(bytes, 32, bytes.size - 32) }.digest()
        System.arraycopy(signature, 0, bytes, 12, 20)

        val checksum = Adler32().apply { update(bytes, 12, bytes.size - 12) }.value
        putU4At(bytes, 8, checksum)
    }

    private fun u2At(bytes: ByteArray, off: Int): Int =
        (bytes[off].toInt() and 0xff) or ((bytes[off + 1].toInt() and 0xff) shl 8)

    private fun u4At(bytes: ByteArray, off: Int): Long =
        (u2At(bytes, off).toLong()) or (u2At(bytes, off + 2).toLong() shl 16)

    private fun putU2At(bytes: ByteArray, off: Int, value: Int) {
        bytes[off] = (value and 0xff).toByte()
        bytes[off + 1] = ((value shr 8) and 0xff).toByte()
    }

    private fun putU4At(bytes: ByteArray, off: Int, value: Long) {
        bytes[off] = (value and 0xff).toByte()
        bytes[off + 1] = ((value shr 8) and 0xff).toByte()
        bytes[off + 2] = ((value shr 16) and 0xff).toByte()
        bytes[off + 3] = ((value shr 24) and 0xff).toByte()
    }

    private class DexReader(private val bytes: ByteArray, start: Int) {
        var pos: Int = start
            private set

        fun u1(): Int = bytes[pos++].toInt() and 0xff

        fun u2(): Int = u1() or (u1() shl 8)

        fun uleb(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                val b = u1()
                result = result or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) break
                shift += 7
            }
            return result
        }
    }

    private fun shouldDrop(name: String): Boolean {
        val lower = name.lowercase()
        if (lower.startsWith("meta-inf/") && (
                lower.endsWith(".sf") || lower.endsWith(".rsa") ||
                    lower.endsWith(".dsa") || lower.endsWith(".ec") ||
                    lower.endsWith(".mf") || lower.contains("pairip")
                )
        ) return true
        return false
    }

    private fun isSplitSignatureBlock(name: String): Boolean {
        val lower = name.lowercase()
        if (!lower.startsWith("meta-inf/")) return false
        return lower.endsWith(".sf") || lower.endsWith(".rsa") ||
            lower.endsWith(".dsa") || lower.endsWith(".ec") ||
            lower.endsWith(".mf") || lower.contains("pairip")
    }
}
