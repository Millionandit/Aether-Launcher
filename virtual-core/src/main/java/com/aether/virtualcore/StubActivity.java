package com.aether.virtualcore;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Toast;

/** Legacy stub kept for manifest compatibility. Real launches use BlackBox proxy components. */
public class StubActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String pkg = getIntent() != null ? getIntent().getStringExtra(VirtualCore.EXTRA_PACKAGE) : null;
        if (pkg != null) {
            boolean ok = VirtualCore.launch(this, pkg);
            if (!ok) {
                String msg = VirtualCore.getLastError();
                if (msg == null || msg.isEmpty()) msg = "Couldn't launch this sandbox app.";
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            }
        }
        finish();
    }
    public static class P1 extends StubActivity {}
    public static class P2 extends StubActivity {}
}
