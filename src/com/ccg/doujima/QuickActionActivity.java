package com.ccg.doujima;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * Translucent zero-flash executor for 1×1 Pinned Home Screen Shortcuts &
 * App-Icon Long-Press Shortcuts. Fires Doujima action in ~20 ms and finishes silently.
 */
public class QuickActionActivity extends Activity {

    public static final String EXTRA_ACTION_ID = "action_id";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        if (intent != null) {
            String actionId = intent.getStringExtra(EXTRA_ACTION_ID);
            if (actionId != null && !actionId.isEmpty()) {
                DoujimaActions.executeActionAsync(this, actionId, true, true);
            }
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
