package com.aether.virtualcore;

import org.json.JSONException;
import org.json.JSONObject;

public class VirtualAppRecord {
    public final String packageName;
    public final String label;
    public final String apkPath;
    public final String source; // imported | cloned
    public final String abi;
    public final boolean usesMicroG;

    public VirtualAppRecord(String packageName, String label, String apkPath, String source, String abi, boolean usesMicroG) {
        this.packageName = packageName;
        this.label = label;
        this.apkPath = apkPath;
        this.source = source;
        this.abi = abi;
        this.usesMicroG = usesMicroG;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("packageName", packageName);
        o.put("label", label);
        o.put("apkPath", apkPath);
        o.put("source", source);
        o.put("abi", abi);
        o.put("usesMicroG", usesMicroG);
        return o;
    }

    public static VirtualAppRecord fromJson(JSONObject o) {
        String apkPath = o.optString("apkPath", null);
        if (apkPath != null && apkPath.isEmpty()) apkPath = null;
        String abi = o.optString("abi", null);
        if (abi != null && abi.isEmpty()) abi = null;
        return new VirtualAppRecord(
                o.optString("packageName"),
                o.optString("label", o.optString("packageName")),
                apkPath,
                o.optString("source", "imported"),
                abi,
                o.optBoolean("usesMicroG", false)
        );
    }
}
