package com.neoapps.neolauncher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.neoapps.neolauncher.compose.pages.preferences.WelcomePage
import com.neoapps.neolauncher.theme.OmegaAppTheme
import com.neoapps.neolauncher.util.prefs

/**
 * Standalone first-launch setup. Registered in the manifest rather than nested
 * inside the PreferenceActivity navigation graph so it always opens on a clean
 * home screen and survives launcher restarts until setup is completed.
 */
class WelcomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OmegaAppTheme {
                WelcomePage(
                    onFinished = {
                        prefs.welcomeShown.setValue(true)
                        runCatching {
                            startActivity(
                                Intent(this, NeoLauncher::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                }
                            )
                        }
                        finish()
                    }
                )
            }
        }
    }

    companion object {
        fun start(context: Context) {
            runCatching {
                context.startActivity(
                    Intent(context, WelcomeActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }
}
