package com.termant.app;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The card is explicitly manual: no model-accessible DOM or screenshot exists. */
final class BrowserCardView extends LinearLayout {
    BrowserCardView(Context context, Chat.Message message) {
        super(context); setOrientation(VERTICAL); int pad = Ui.dp(context, 12); setPadding(pad, pad, pad, pad);
        GradientDrawable back = Ui.rounded(context, Theme.surface(), 16); back.setStroke(Ui.dp(context, 1), Theme.outline()); setBackground(back);
        boolean active = ChatBrowser.active(message);
        String domain = ChatBrowser.domain(message);
        boolean agent = ChatBrowser.agent(message);
        TextView title = new TextView(context); title.setText((agent ? "Agent browser" : domain.isEmpty() ? "Manual browser" : domain)
                + (active ? "  ·  " + (agent ? ChatBrowser.agentStatus(message) : "Open") : "  ·  Closed"));
        title.setTextColor(Theme.text()); title.setTextSize(15); title.setTypeface(Ui.medium()); addView(title);
        TextView privacy = new TextView(context); privacy.setText(agent
                ? "Interactive page controls are shared with the agent. Login and sensitive actions need you."
                : "Manual only. Page content and credentials are not shared with the agent.");
        privacy.setTextColor(Theme.muted()); privacy.setTextSize(13); privacy.setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8)); addView(privacy);
        byte[] thumbnail = ChatBrowser.preview(message);
        if (active && thumbnail != null) {
            SecurePreview picture = new SecurePreview(context, thumbnail);
            LayoutParams size = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            size.bottomMargin = Ui.dp(context, 8); addView(picture, size);
        }
        if (agent) {
            for (String step : ChatBrowser.agentSteps(message)) {
                TextView line = new TextView(context); line.setText(step); line.setTextColor(Theme.muted()); line.setTextSize(12); addView(line);
            }
            if (ChatBrowser.approvalPending(message)) {
                TextView prompt = new TextView(context); prompt.setText(ChatBrowser.approvalPrompt(message));
                prompt.setTextColor(Theme.text()); prompt.setPadding(0, Ui.dp(context, 8), 0, Ui.dp(context, 8)); addView(prompt);
                LinearLayout choices = new LinearLayout(context);
                TextView allow = button(context, "Allow", true); allow.setOnClickListener(v -> ChatBrowser.decide(message, true));
                TextView deny = button(context, "Deny", false); deny.setOnClickListener(v -> ChatBrowser.decide(message, false));
                choices.addView(allow, new LayoutParams(Ui.dp(context, 84), Ui.dp(context, 40)));
                LayoutParams gap = new LayoutParams(Ui.dp(context, 84), Ui.dp(context, 40)); gap.leftMargin = Ui.dp(context, 8);
                choices.addView(deny, gap); addView(choices);
            }
        }
        if (active) {
            LinearLayout buttons = new LinearLayout(context); buttons.setOrientation(HORIZONTAL);
            TextView open = button(context, agent ? "Take Over" : "Open", true); open.setOnClickListener(v -> ChatBrowser.open(context, message));
            TextView stop = button(context, "Stop", false); stop.setOnClickListener(v -> ChatBrowser.stop(message));
            buttons.addView(open, new LayoutParams(Ui.dp(context, agent ? 104 : 84), Ui.dp(context, 40)));
            LayoutParams sp = new LayoutParams(Ui.dp(context, 84), Ui.dp(context, 40)); sp.leftMargin = Ui.dp(context, 8); buttons.addView(stop, sp); addView(buttons);
        }
    }
    /** A secure surface is excluded from system screenshots and accessibility screen capture. */
    private static final class SecurePreview extends android.view.SurfaceView implements android.view.SurfaceHolder.Callback {
        private final byte[] jpeg;
        SecurePreview(Context context, byte[] jpeg) {
            super(context); this.jpeg = jpeg; setSecure(true);
            setContentDescription("Private browser preview, visible only on this device");
            getHolder().addCallback(this);
        }
        @Override protected void onMeasure(int width, int height) {
            int w = android.view.View.MeasureSpec.getSize(width);
            setMeasuredDimension(w, Math.max(1, w * 9 / 16));
        }
        @Override public void surfaceCreated(android.view.SurfaceHolder holder) { drawPreview(holder); }
        @Override public void surfaceChanged(android.view.SurfaceHolder holder, int format, int width, int height) { drawPreview(holder); }
        @Override public void surfaceDestroyed(android.view.SurfaceHolder holder) { }
        private void drawPreview(android.view.SurfaceHolder holder) {
            android.graphics.Bitmap bitmap = null; android.graphics.Canvas canvas = null;
            try {
                bitmap = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
                canvas = holder.lockCanvas();
                if (canvas != null && bitmap != null) canvas.drawBitmap(bitmap, null,
                        new android.graphics.Rect(0, 0, canvas.getWidth(), canvas.getHeight()), null);
            } catch (RuntimeException | OutOfMemoryError ignored) {
                // A missing preview is safer than exposing page content through a fallback view.
            } finally {
                if (canvas != null) try { holder.unlockCanvasAndPost(canvas); } catch (RuntimeException ignored) { }
                if (bitmap != null) bitmap.recycle();
            }
        }
    }
    private static TextView button(Context c, String label, boolean primary) {
        TextView view = new TextView(c); view.setText(label); view.setGravity(Gravity.CENTER);
        view.setTextColor(primary ? Theme.onAccent() : Theme.text());
        view.setBackground(Ui.rounded(c, primary ? Theme.accent() : Theme.surfaceHigh(), 999)); return view;
    }
}
