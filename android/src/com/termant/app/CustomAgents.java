package com.termant.app;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** User-created chat agents. IDs are random and are never derived from filenames or prompts. */
final class CustomAgents {
    private static final String PREFS = "termant_custom_agents";
    private CustomAgents() { }
    static final class Agent {
        final String id, name;
        Agent(String id, String name) { this.id = id; this.name = name; }
    }
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    static List<Agent> list(Context c) {
        List<Agent> out = new ArrayList<>();
        try {
            JSONArray all = new JSONArray(prefs(c).getString("agents", "[]"));
            for (int i = 0; i < all.length() && out.size() < 30; i++) {
                JSONObject o = all.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id"), name = o.optString("name").trim();
                if (id.matches("custom_[a-f0-9]{32}") && !name.isEmpty() && name.length() <= 40)
                    out.add(new Agent(id, name));
            }
        } catch (Exception ignored) { }
        return out;
    }
    static String name(Context c, String id) {
        for (Agent agent : list(c)) if (agent.id.equals(id)) return agent.name;
        return "";
    }
    static synchronized String add(Context c, String name, String style) {
        String cleaned = name == null ? "" : name.replaceAll("[\\p{Cntrl}]", " ").trim();
        if (cleaned.isEmpty() || cleaned.length() > 40 || list(c).size() >= 30) return "";
        String id = "custom_" + UUID.randomUUID().toString().replace("-", "");
        try {
            JSONArray all = new JSONArray(prefs(c).getString("agents", "[]"));
            all.put(new JSONObject().put("id", id).put("name", cleaned));
            if (!prefs(c).edit().putString("agents", all.toString()).commit()) return "";
            Config.setPersonaStyle(c, id, style);
            return id;
        } catch (Exception e) { return ""; }
    }
}
