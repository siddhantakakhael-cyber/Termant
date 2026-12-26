package com.termant.app;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A small call control owned by the live CallActivity, never a second call. */
final class CallPill {
    interface Actions { void open(); void mute(); void end(); }
    private final Context context;
    private final WindowManager manager;
    private final WindowManager.LayoutParams params;
    private final LinearLayout view;
    private final Actions actions;
    private final float density;
    private boolean expanded, muted;

    static CallPill show(Context app, Actions actions) {
        Context host = ScreenService.get() != null ? ScreenService.get() : app;
        if (!(host instanceof ScreenService) && !Overlay.allowed(host)) return null;
        try { return new CallPill(host, actions); }
        catch (Exception e) { Log.e("Termant", "call capsule: cannot show", e); return null; }
    }

    private CallPill(Context context, Actions actions) {
        this.context = context; this.actions = actions;
        density = context.getResources().getDisplayMetrics().density;
        manager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        int type = context instanceof ScreenService ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                : Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        params = new WindowManager.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36), type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.setTitle("Termant call capsule");
        view = new LinearLayout(context);
        view.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable(); bg.setColor(0xff000000); bg.setCornerRadius(dp(24));
        view.setBackground(bg);
        render();
        manager.addView(view, params);
    }
    private int dp(float n) { return Math.round(n * density); }
    private void render() {
        view.removeAllViews();
        view.setPadding(dp(12), 0, dp(12), 0);
        if (!expanded) {
            TextView compact = new TextView(context);
            compact.setText("●  Termant  ▮▯▮"); compact.setTextColor(0xffb5cfff);
            compact.setTextSize(13); compact.setGravity(Gravity.CENTER);
            compact.setContentDescription(context.getString(R.string.call_expand));
            compact.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                expanded = true; params.height = dp(64); params.y = dp(8); render();
                try { manager.updateViewLayout(view, params); } catch (Exception ignored) { }
            }});
            view.addView(compact, new LinearLayout.LayoutParams(dp(170), ViewGroup.LayoutParams.MATCH_PARENT));
            return;
        }
        LinearLayout title = new LinearLayout(context); title.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(context); name.setText("Termant"); name.setTextColor(0xffffffff);
        name.setTextSize(15); name.setTypeface(Typeface.DEFAULT_BOLD); title.addView(name);
        TextView state = new TextView(context); state.setText(muted ? R.string.call_muted : R.string.call_listening);
        state.setTextColor(0xffa0a5ae); state.setTextSize(12); title.addView(state);
        title.setContentDescription(context.getString(R.string.call_pill_open));
        title.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { actions.open(); }});
        view.addView(title, new LinearLayout.LayoutParams(dp(150), ViewGroup.LayoutParams.WRAP_CONTENT));
        button(R.drawable.ic_mic, muted ? R.string.call_unmute : R.string.call_mute, 0xff303238,
                new View.OnClickListener() { @Override public void onClick(View v) {
                    muted = !muted; actions.mute(); render();
                }});
        button(R.drawable.ic_call, R.string.call_end, 0xffef4e55,
                new View.OnClickListener() { @Override public void onClick(View v) { actions.end(); }});
    }
    private void button(int icon, int label, int color, View.OnClickListener click) {
        ImageView image = Ui.iconButton(context, icon, context.getString(label), 0xffffffff, 44, 20);
        GradientDrawable bg = new GradientDrawable(); bg.setColor(color); bg.setShape(GradientDrawable.OVAL);
        image.setBackground(bg); image.setOnClickListener(click);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(44), dp(44)); size.leftMargin = dp(8);
        view.addView(image, size);
    }
    void hide() { try { manager.removeView(view); } catch (Exception ignored) { } }
}
