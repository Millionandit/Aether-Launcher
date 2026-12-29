package com.aether.virtualcore;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Trampoline activity for sandbox entries.
 * Renders immediate loading UI, then performs sandbox launch IPC off the main thread.
 */
public class VirtualAppLaunchActivity extends Activity {
    public static final String EXTRA_USER_ID = "virtual_user_id";

    private static final ExecutorService LAUNCH_EXECUTOR = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean launchAttempted = false;
    private volatile boolean finished = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildLoadingView());

        final Intent intent = getIntent();
        final String pkg = intent != null ? intent.getStringExtra(VirtualCore.EXTRA_PACKAGE) : null;
        final int userId = intent != null ? intent.getIntExtra(EXTRA_USER_ID, BlackBoxCore.USER_ID) : BlackBoxCore.USER_ID;
        if (pkg == null || pkg.isEmpty()) {
            Toast.makeText(this, "Couldn't launch sandbox app: missing package name.", Toast.LENGTH_LONG).show();
            finishOnce();
            return;
        }

        launchAttempted = true;
        LAUNCH_EXECUTOR.execute(() -> {
            String error = null;
            try {
                VirtualCore.init(getApplicationContext());
                boolean ok = BlackBoxCore.get().launchApk(pkg, userId);
                if (!ok) {
                    String msg = VirtualCore.getLastError();
                    if (msg == null || msg.isEmpty()) {
                        msg = "Couldn't launch this sandbox app. Try re-importing the APK/APKS/XAPK file.";
                    }
                    error = msg;
                }
            } catch (Throwable t) {
                error = VirtualCore.friendlyError(t, "Couldn't launch this sandbox app due to an unexpected error.");
            }

            final String finalError = error;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed() || finished) return;
                if (finalError != null) {
                    Toast.makeText(VirtualAppLaunchActivity.this, finalError, Toast.LENGTH_LONG).show();
                    finishOnce();
                }
                // On success, the sandboxed activity takes foreground and this trampoline finishes in onStop().
            });
        });
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Once the virtual app (or another UI) takes foreground after launch attempt, clean up trampoline.
        if (launchAttempted && !isChangingConfigurations()) {
            finishOnce();
        }
    }

    private void finishOnce() {
        if (finished) return;
        finished = true;
        if (!isFinishing()) {
            finish();
        }
    }

    private FrameLayout buildLoadingView() {
        FrameLayout root = new FrameLayout(this);
        root.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        root.setBackgroundColor(Color.parseColor("#CC121212"));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(24);
        content.setPadding(pad, pad, pad, pad);

        ProgressBar progress = new ProgressBar(this);
        content.addView(progress, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView text = new TextView(this);
        text.setText("Starting sandbox...");
        text.setTextColor(Color.WHITE);
        text.setTextSize(16f);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        textLp.topMargin = dp(16);
        content.addView(text, textLp);

        FrameLayout.LayoutParams contentLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        contentLp.gravity = Gravity.CENTER;
        root.addView(content, contentLp);
        return root;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
