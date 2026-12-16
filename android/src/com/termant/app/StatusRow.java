package com.termant.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The line that stands above the message box while the agent works: it says which
 * process is running (thinking, running a command, working on the screen) and the
 * line it is working on, and while the screen is the work a small window shows the
 * newest picture of the screen the agent has seen. When the work is done, the line
 * goes away; the words of the answer keep their own steps in the reply.
 */
final class StatusRow extends LinearLayout {
    /** One picture for each kind of work, in the order of R.array.activity_titles. */
    private static final int[] ICONS = {
            R.drawable.ic_bolt, R.drawable.ic_cloud, R.drawable.ic_bulb, R.drawable.ic_edit,
            R.drawable.ic_terminal, R.drawable.ic_box, R.drawable.ic_phone, R.drawable.ic_layers,
            R.drawable.ic_branch, R.drawable.ic_file, R.drawable.ic_edit, R.drawable.ic_search,
            R.drawable.ic_globe, R.drawable.ic_external, R.drawable.ic_list, R.drawable.ic_chat,
            R.drawable.ic_plug, R.drawable.ic_clock, R.drawable.ic_eye, R.drawable.ic_help,
            R.drawable.ic_bolt};

    private Chat chat;
    private final String[] titles;
    private final TextView title, detail;
    private final ImageView icon, preview;
    private final android.os.Handler tick = new android.os.Handler();
    private long lastPreviewAt;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            update();
            if (chat != null && chat.isBusy()) tick.postDelayed(this, 700);
        }
    };

    StatusRow(Context context) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setClipToOutline(true);
        setPadding(dp(12), dp(8), dp(12), dp(8));
        setBackground(Ui.card(context, 14));
        titles = getResources().getStringArray(R.array.activity_titles);

        preview = new ImageView(context);
        preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        preview.setVisibility(GONE);
        addView(preview, new LayoutParams(dp(36), dp(50)));

        icon = new ImageView(context);
        LayoutParams iconSize = new LayoutParams(dp(18), dp(18));
        iconSize.leftMargin = dp(10);
        addView(icon, iconSize);

        LinearLayout words = new LinearLayout(context);
        words.setOrientation(VERTICAL);
        title = new TextView(context);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Theme.text());
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        detail = new TextView(context);
        detail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        detail.setTypeface(Typeface.MONOSPACE);
        detail.setTextColor(Theme.muted());
        detail.setSingleLine(true);
        detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        words.addView(title);
        words.addView(detail);
        LayoutParams wordsSize = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        wordsSize.leftMargin = dp(10);
        addView(words, wordsSize);

        setVisibility(GONE);
    }

    /** Follows this chat from now on; the row stands while it is busy and goes away when it is not. */
    void bind(Chat c) {
        stop();
        chat = c;
        if (c == null) {
            setVisibility(GONE);
        } else {
            start();
        }
    }

    /** Starts following the chat; a stopped row is as quiet as it was. */
    void start() {
        stop();
        tick.post(poll);
    }

    void stop() {
        tick.removeCallbacks(poll);
    }

    private void update() {
        if (chat == null || !chat.isBusy()) {
            setVisibility(GONE);
            return;
        }
        setVisibility(VISIBLE);
        int act = chat.activity();
        if (act < 0 || act >= titles.length) act = 0;
        icon.setImageDrawable(Ui.icon(getContext(), ICONS[act], Theme.text()));
        title.setText(titles[act]);
        String d = chat.activityDetail();
        if (d == null || d.isEmpty()) d = chat.status();
        if (d == null || d.isEmpty()) {
            detail.setVisibility(GONE);
        } else {
            detail.setVisibility(VISIBLE);
            detail.setText(d);
        }
        // the little window: while the screen is the work, it shows what the agent
        // last saw there; the agent's own reads keep it coming, no pictures of our own
        if (act == Chat.ACT_SCREEN) {
            long at = ScreenService.previewAt();
            if (at != 0 && at != lastPreviewAt
                    && android.os.SystemClock.uptimeMillis() - at < 120000) {
                byte[] bytes = ScreenService.preview();
                if (bytes != null) {
                    Bitmap b = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (b != null) {
                        preview.setImageBitmap(b);
                        preview.setVisibility(VISIBLE);
                        lastPreviewAt = at;
                        return;
                    }
                }
            }
            if (previewAtIsOld()) preview.setVisibility(GONE);
        } else {
            preview.setVisibility(GONE);
        }
    }

    /** A picture a minute old is not a window, it is a memory: hide it. */
    private boolean previewAtIsOld() {
        long at = ScreenService.previewAt();
        return at == 0 || android.os.SystemClock.uptimeMillis() - at >= 120000;
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics());
    }
}
