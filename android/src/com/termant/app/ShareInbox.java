package com.termant.app;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import java.util.ArrayList;
import java.util.List;

/** Attachments copied asynchronously are held for the chat which received them. */
final class ShareInbox {
    private ShareInbox() { }
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("termant_share_inbox", Context.MODE_PRIVATE); }
    static synchronized void add(Context c, String chatId, String path) {
        if (chatId == null || chatId.isEmpty() || path == null || !path.startsWith("/root/uploads/")) return;
        try {
            JSONArray items = new JSONArray(prefs(c).getString(chatId, "[]"));
            for (int i = 0; i < items.length(); i++) if (path.equals(items.optString(i))) return;
            items.put(path);
            prefs(c).edit().putString(chatId, items.toString()).commit();
        } catch (Exception ignored) { }
    }
    static synchronized List<String> take(Context c, String chatId, int limit) {
        List<String> got = new ArrayList<>();
        if (chatId == null || chatId.isEmpty() || limit <= 0) return got;
        try {
            JSONArray items = new JSONArray(prefs(c).getString(chatId, "[]"));
            JSONArray remaining = new JSONArray();
            for (int i = 0; i < items.length(); i++) {
                String path = items.optString(i);
                if (!path.startsWith("/root/uploads/")) continue;
                if (got.size() < limit) got.add(path); else remaining.put(path);
            }
            SharedPreferences.Editor edit = prefs(c).edit();
            if (remaining.length() == 0) edit.remove(chatId); else edit.putString(chatId, remaining.toString());
            if (!edit.commit()) got.clear();
        } catch (Exception ignored) { got.clear(); }
        return got;
    }
}
