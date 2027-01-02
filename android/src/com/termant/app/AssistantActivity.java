package com.termant.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;

/** ACTION_ASSIST fallback. External invocations cannot start recording without a tap. */
public final class AssistantActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setGravity(Gravity.BOTTOM);
        int height = Math.round(72 * getResources().getDisplayMetrics().density);
        setContentView(AssistantBar.create(this, () -> {
            startActivity(new Intent(this, AssistantEntryActivity.class));
            finish();
        }, this::finish));
        getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT, height);
    }
}
