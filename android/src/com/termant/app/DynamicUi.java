package com.termant.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/** Validated, reversible data for the chat's optional runtime UI. No executable code. */
final class DynamicUi {
    private static final String PREFS = "termant_dynamic_ui";
    private static final Set<String> ROOT = names("schemaVersion", "appTitle", "chatStyle", "homeTabsOrder", "settingsSectionsOrder", "title", "hint", "body_sp", "background", "bubble", "density", "bubble_side", "show", "shortcuts");
    private static final Set<String> CHAT_STYLE = names("fontSize", "bubbleRadius");
    private static final Set<String> SHOW = names("new_chat", "terminal", "attachment", "voice", "call");
    private static final Set<String> SHORTCUT = names("id", "label", "prompt");
    private DynamicUi() { }

    private static Set<String> names(String... values) { return new HashSet<>(Arrays.asList(values)); }
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    static String current(Context c) { return prefs(c).getString("current", "{}"); }

    private static void keys(JSONObject object, Set<String> allowed) throws Exception {
        Iterator<String> it = object.keys();
        while (it.hasNext()) if (!allowed.contains(it.next())) throw new Exception("Unknown field in UI configuration");
    }
    private static String text(JSONObject object, String key, int max) throws Exception {
        Object raw = object.opt(key);
        if (!(raw instanceof String)) throw new Exception(key + " must be text");
        String s = ((String) raw).trim();
        if (s.isEmpty() || s.length() > max) throw new Exception(key + " length is invalid");
        for (int i = 0; i < s.length(); i++) if (Character.isISOControl(s.charAt(i)))
            throw new Exception(key + " cannot contain control characters");
        return s;
    }
    private static void color(JSONObject root, String key, boolean dark) throws Exception {
        if (!root.has(key)) return;
        String color = text(root, key, 7);
        if (!color.matches("#[0-9a-fA-F]{6}")) throw new Exception(key + " must be #RRGGBB");
        int n = Color.parseColor(color);
        // Keep normal text readable; user messages use dark text on a light bubble.
        double light = 0.2126 * Color.red(n) + 0.7152 * Color.green(n) + 0.0722 * Color.blue(n);
        if ((dark && light > 75) || (!dark && light < 160)) throw new Exception(key + " lacks contrast");
    }

    private static void clamp(JSONObject object, String key, int min, int max) throws Exception {
        if (!object.has(key)) return;
        Object value = object.get(key);
        if (!(value instanceof Integer || value instanceof Long)) throw new Exception(key + " must be an integer");
        long number = ((Number) value).longValue();
        object.put(key, (int) Math.max(min, Math.min(max, number)));
    }

    private static void order(JSONObject root, String key, String... allowed) throws Exception {
        if (!root.has(key)) return;
        JSONArray array = root.getJSONArray(key);
        Set<String> remaining = names(allowed);
        if (array.length() != remaining.size()) throw new Exception(key + " must contain every section exactly once");
        for (int i = 0; i < array.length(); i++) {
            Object item = array.get(i);
            if (!(item instanceof String) || !remaining.remove(item)) throw new Exception(key + " contains an invalid or duplicate section");
        }
    }

    /** Reject unsupported keys and actions rather than interpreting them as code. */
    static JSONObject validate(String json) throws Exception {
        if (json == null || json.length() > 12000) throw new Exception("UI configuration is too large");
        StrictJson.object(json);
        org.json.JSONTokener parser = new org.json.JSONTokener(json);
        Object parsed = parser.nextValue();
        if (!(parsed instanceof JSONObject) || parser.nextClean() != 0) throw new Exception("Expected one JSON object");
        JSONObject root = (JSONObject) parsed; keys(root, ROOT);
        if (root.has("schemaVersion")) {
            Object v = root.get("schemaVersion");
            if (!(v instanceof Integer || v instanceof Long) || ((Number) v).longValue() != 1)
                throw new Exception("Unsupported UI schema version");
        }
        if (root.has("appTitle")) text(root, "appTitle", 32);
        if (root.has("chatStyle")) {
            JSONObject style = root.getJSONObject("chatStyle"); keys(style, CHAT_STYLE);
            clamp(style, "fontSize", 13, 24);
            clamp(style, "bubbleRadius", 0, 40);
        }
        order(root, "homeTabsOrder", "chats", "tasks", "approvals", "settings");
        order(root, "settingsSectionsOrder", "voice", "model", "phone", "privacy", "theme", "about");
        if (root.has("title")) text(root, "title", 32);
        if (root.has("hint")) text(root, "hint", 80);
        if (root.has("body_sp")) {
            Object n = root.get("body_sp");
            if (!(n instanceof Integer || n instanceof Long) || ((Number)n).longValue() < 13 || ((Number)n).longValue() > 24)
                throw new Exception("body_sp must be an integer from 13 to 24");
        }
        if (root.has("density") && !names("comfortable", "compact").contains(text(root, "density", 16)))
            throw new Exception("density must be comfortable or compact");
        if (root.has("bubble_side") && !names("left", "right").contains(text(root, "bubble_side", 8)))
            throw new Exception("bubble_side must be left or right");
        color(root, "background", true); color(root, "bubble", false);
        if (root.has("show")) {
            JSONObject show = root.getJSONObject("show"); keys(show, SHOW);
            Iterator<String> it = show.keys();
            while (it.hasNext()) if (!(show.get(it.next()) instanceof Boolean)) throw new Exception("show values must be true or false");
        }
        if (root.has("shortcuts")) {
            JSONArray all = root.getJSONArray("shortcuts");
            if (all.length() > 8) throw new Exception("At most 8 shortcuts");
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < all.length(); i++) {
                JSONObject item = all.getJSONObject(i); keys(item, SHORTCUT);
                String id = text(item, "id", 30);
                if (!id.matches("[a-z][a-z0-9-]{1,29}") || !ids.add(id)) throw new Exception("Shortcut ID invalid or duplicated");
                text(item, "label", 32); text(item, "prompt", 300);
            }
        }
        return root;
    }

    static JSONObject load(Context c) {
        try { return validate(current(c)); } catch (Exception ignored) { return new JSONObject(); }
    }

    private static List<String> history(SharedPreferences p) {
        List<String> result = new java.util.ArrayList<>();
        try {
            if (p.contains("history")) {
                JSONArray all = new JSONArray(p.getString("history", "[]"));
                for (int i = Math.max(0, all.length() - UiHistory.LIMIT); i < all.length(); i++) {
                    String item = all.getString(i); validate(item); result.add(item);
                }
            } else if (p.contains("previous")) {
                String item = p.getString("previous", "{}"); validate(item); result.add(item);
            }
        } catch (Exception ignored) { result.clear(); }
        return result;
    }

    static synchronized void set(Context c, String json) throws Exception {
        JSONObject valid = validate(json);
        for (String secret : Config.keys(c).values()) {
            if (secret != null && secret.length() >= 8 && json.contains(secret))
                throw new Exception("Saved API keys cannot be stored in UI configuration");
        }
        SharedPreferences p = prefs(c);
        List<String> snapshots = UiHistory.push(history(p), current(c));
        if (!p.edit().putString("history", new JSONArray(snapshots).toString())
                .remove("previous").remove("redo").putString("current", valid.toString()).commit())
            throw new Exception("Could not save UI configuration");
    }
    static synchronized boolean undo(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        List<String> snapshots = history(p);
        String previous;
        if (!snapshots.isEmpty()) previous = snapshots.remove(snapshots.size() - 1);
        else if (p.contains("redo")) previous = p.getString("redo", "{}");
        else return false;
        validate(previous);
        String present = current(c);
        if (!p.edit().putString("history", new JSONArray(snapshots).toString()).remove("previous")
                .putString("redo", present).putString("current", previous).commit())
            throw new Exception("Could not undo UI configuration");
        return true;
    }
    static synchronized void reset(Context c) throws Exception { set(c, "{}"); }

    private static void approve(TermService service, String question) throws Exception {
        String answer = Ask.ask(service, question, Arrays.asList("Apply", "Cancel"));
        if (!"Apply".equals(answer)) throw new PhoneBridge.Refused("The UI change was not approved; nothing changed.");
    }

    static String command(TermService c, List<String> args) throws Exception {
        if (args.size() < 2 || "help".equals(args.get(1))) return
                "phone ui show | set 'JSON' | undo | reset\n"
                + "JSON keys: schemaVersion (1), appTitle, chatStyle {fontSize,bubbleRadius}, homeTabsOrder [chats,tasks,approvals,settings], settingsSectionsOrder [voice,model,phone,privacy,theme,about], title, hint, body_sp (13-24), background (dark #RRGGBB), bubble (light #RRGGBB), "
                + "density (comfortable|compact), bubble_side (left|right), show {new_chat,terminal,attachment,voice,call}, shortcuts [{id,label,prompt}]. "
                + "A shortcut only adds its prompt to the draft after the user reviews it; it never runs code or sends automatically. "
                + "Changes require the user's approval. Chat history, menu, settings, send/stop and recovery cannot be removed.\n"
                + "Example: phone ui set '{\"title\":\"My Termant\",\"body_sp\":18,\"shortcuts\":[{\"id\":\"timer\",\"label\":\"Timer\",\"prompt\":\"Set a timer for five minutes\"}]}'";
        String op = args.get(1);
        if ("show".equals(op) && args.size() == 2) return current(c);
        if ("set".equals(op) && args.size() == 3) {
            JSONObject proposed = validate(args.get(2));
            for (String secret : Config.keys(c).values()) if (secret != null && secret.length() >= 8 && args.get(2).contains(secret))
                throw new PhoneBridge.Refused("Saved API keys cannot be stored in UI configuration");
            String preview = proposed.toString();
            if (preview.length() > 440) preview = preview.substring(0, 440) + "…";
            approve(c, "Apply this chat UI configuration?\n\n" + preview
                    + "\n\nShortcuts show their full prompt before adding it to your draft.");
            set(c, args.get(2)); MainActivity.dynamicUiChanged(); return "Chat UI updated. Undo: phone ui undo";
        }
        if ("undo".equals(op) && args.size() == 2) {
            if (history(prefs(c)).isEmpty() && !prefs(c).contains("redo")) return "No previous UI configuration.";
            approve(c, "Restore the previous custom chat UI? Chats, keys, models and drafts stay.");
            if (!undo(c)) return "No previous UI configuration.";
            MainActivity.dynamicUiChanged(); return "Previous chat UI restored.";
        }
        if ("reset".equals(op) && args.size() == 2) {
            approve(c, "Restore the default chat UI and remove custom shortcuts? Chats, keys, models and drafts stay.");
            reset(c); MainActivity.dynamicUiChanged(); return "Default chat UI restored; undo remains available.";
        }
        throw new PhoneBridge.Refused("usage: phone ui show | set 'JSON' | undo | reset (see: phone ui help)");
    }
}
