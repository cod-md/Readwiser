package com.codmd.readwiser;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/**
 * No launcher icon exists for Readwiser. If the user taps "Open" from inside
 * Vector/LSPosed Manager, this activity immediately opens Readest and tells them
 * where the injected Readwiser panel lives.
 */
public class LaunchReadestActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent launch = getPackageManager().getLaunchIntentForPackage(Constants.TARGET_PACKAGE);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launch);
            Toast.makeText(
                    this,
                    "Readwiser is inside Readest → Settings → Integrations → Readwiser (or tap RW)",
                    Toast.LENGTH_LONG
            ).show();
        } else {
            Toast.makeText(
                    this,
                    "Readest (" + Constants.TARGET_PACKAGE + ") is not installed.",
                    Toast.LENGTH_LONG
            ).show();
        }
        finish();
    }
}
