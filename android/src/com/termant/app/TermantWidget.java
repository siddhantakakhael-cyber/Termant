package com.termant.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * The agent's face on the home screen: its name, what it is doing, and the
 * way in. The service redraws it whenever the chat moves; it is also redrawn
 * when the phone asks for the usual widget things.
 */
public class TermantWidget extends AppWidgetProvider {

    @Override
    public void onReceive(Context c, Intent i) {
        super.onReceive(c, i);
        push(c);
    }

    /** One widget, however many homes it is on. */
    static void push(Context c) {
        try {
            AppWidgetManager am = AppWidgetManager.getInstance(c);
            int[] ids = am.getAppWidgetIds(new ComponentName(c, TermantWidget.class));
            if (ids.length == 0) return;
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_termant);
            v.setTextViewText(R.id.widget_detail, detail(c));
            Intent open = new Intent(c, MainActivity.class);
            v.setOnClickPendingIntent(R.id.widget_root,
                    PendingIntent.getActivity(c, 0, open,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            for (int id : ids) am.updateAppWidget(id, v);
        } catch (Exception e) {
            // the widget is a face, not a promise
        }
    }

    /** What the agent is doing right now; "ready" when it is doing nothing. */
    private static String detail(Context c) {
        String ready = c.getString(R.string.widget_ready);
        TermService s = TermService.get();
        if (s != null && s.chat != null) {
            if (s.chat.isBusy()) {
                if (!s.chat.status().isEmpty()) return c.getString(R.string.activity_setup);
                String[] titles = c.getResources().getStringArray(R.array.activity_titles);
                int activity = s.chat.activity();
                if (activity >= 0 && activity < titles.length) return titles[activity];
            }
        }
        return ready;
    }
}
