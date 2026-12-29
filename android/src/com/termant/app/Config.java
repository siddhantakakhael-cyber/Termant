package com.termant.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.system.Os;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The agent's settings: model, workspace folder and the user's own API keys. */
final class Config {
    /** The model that runs on the phone itself (see LocalModel); a name OpenCode knows. */
    static final String LOCAL_MODEL_ID = LocalModel.MODEL_ID;
    /** Model services a key can be entered for: {name shown, environment variable OpenCode reads}. */
    static final String[][] PROVIDERS = {
            {"Anthropic (Claude)", "ANTHROPIC_API_KEY"},
            {"OpenAI (GPT)", "OPENAI_API_KEY"},
            {"Google Gemini", "GOOGLE_GENERATIVE_AI_API_KEY"},
            {"OpenRouter", "OPENROUTER_API_KEY"},
            {"Groq", "GROQ_API_KEY"},
            {"DeepSeek", "DEEPSEEK_API_KEY"},
            {"Cerebras", "CEREBRAS_API_KEY"},
            {"Mistral", "MISTRAL_API_KEY"},
    };
    /** Optional keys for web search services: {name shown, environment variable, OpenCode's name for it}. */
    static final String[][] SEARCH_KEYS = {
            {"Exa", "EXA_API_KEY", "exa"},
            {"Tavily", "TAVILY_API_KEY", "tavily"},
    };
    /** The GitHub token; `gh` reads it by this name, and github.sh hands it to git. */
    static final String GITHUB_KEY = "GH_TOKEN", GITHUB_USER = "GITHUB_USER", GITHUB_EMAIL = "GITHUB_EMAIL";
    /** Path inside Ubuntu of the file that signs git and gh in with that token. */
    static final String GITHUB_FILE = "/usr/local/lib/termant/github.sh";
    /** Free models to fall back on before the real list has been fetched.
     *  First is the default free model: on the arena's leaderboard the efficient
     *  pick (the best score for the price, among the free ones) is Muse Ember 1.1. */
    private static final String[] KNOWN_FREE = {
            "opencode/muse-ember-1.1-free", "opencode/big-pickle",
            "opencode/glm-5.3-flash-free", "opencode/deepseek-v4.1-flash-free",
            "opencode/minimax-m3.1-flash-free", "opencode/subq-savant-1.4-free",
            "opencode/flint-v1.1-free", "opencode/seaglass-alpha-free",
    };
    /** Termant's own commands in Ubuntu (guest/kit); the agent may run them without asking. */
    static final String[] KIT_TOOLS = {"safe", "tidy", "study", "readfile", "me", "watch", "diary", "draw", "apilayer"};
    /** Shell commands OpenCode refuses outright, for the main agent and its helpers. */
    static final String[] NEVER = {
            "rm /sdcard*", "rm -* /sdcard*", "rm /storage*", "rm -* /storage*",
            "rm -* /", "rm -* ~", "rm -* ~/", "rm -* /root", "rm -* /root/",
            "mkfs*", "dd * of=/dev/*",
    };
    /** How long the app stays on a model it switched to before trying the chosen one again. */
    private static final long SWITCH_LASTS_MS = 3 * 60 * 60 * 1000;
    static final long NO_ENDPOINTS_COOLDOWN_MS = 20 * 60 * 1000L;
    private static final String COOLDOWN_PREFIX = "model_cooldown:";
    static final int MAX_ATTEMPTS = 5;
    /** Path inside Ubuntu of the file with the agent's notes and own tools, which OpenCode reads in every chat. */
    static final String LEARNED_FILE = "/root/.config/termant/learned.md";
    static final String DEFAULT_WORKSPACE = "/root/workspace";
    /** Path inside Ubuntu of the file with the keys; the chat and login shells read it. */
    static final String KEYS_FILE = "/root/.config/termant/keys.env";

    private static final Pattern KEY_LINE = Pattern.compile("^export ([A-Z0-9_]+)='([^']*)'$");

    private Config() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("termant", Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------ model

    /** "provider/model", or "" to let OpenCode choose (a free model unless a key is set). */
    static String model(Context c) {
        String value = prefs(c).getString("model", "");
        return removedModel(value) ? "" : value;
    }

    static void setModel(Context c, String model) {
        SharedPreferences.Editor e = prefs(c).edit().putString("model", model).remove("switched")
                .remove("switched_until").remove(COOLDOWN_PREFIX + model);
        // Chosen by hand: try it first, even if OpenCode's free allowance was used up a while ago.
        if (onFreeAllowance(model)) e.remove("free_limit_until");
        e.apply();
    }

    /** The model in use right now: the chosen one, or the one auto-switch moved to. */
    static String activeModel(Context c) {
        SharedPreferences p = prefs(c);
        String switched = p.getString("switched", "");
        if (!switched.isEmpty() && isFree(switched) && autoSwitch(c)
                && System.currentTimeMillis() < p.getLong("switched_until", p.getLong("switched_at", 0) + SWITCH_LASTS_MS)
                && modelCooldownUntil(c, switched) == 0) {
            return switched;
        }
        return model(c);
    }

    /** Remembers that the chosen model stopped answering and this one worked. */
    static void setSwitched(Context c, String model) {
        setSwitchedUntil(c, model, System.currentTimeMillis() + SWITCH_LASTS_MS);
    }

    static void setSwitchedUntil(Context c, String model, long until) {
        long now = System.currentTimeMillis();
        if (until <= now) return;
        prefs(c).edit().putString("switched", model).putLong("switched_at", now)
                .putLong("switched_until", until).apply();
    }

    /** Transient no-endpoint failures are not evidence that a model is permanently gone. */
    static long coolDownModel(Context c, String model) {
        if (model == null || !model.startsWith("openrouter/") || model.length() > 512) return 0;
        long until = System.currentTimeMillis() + NO_ENDPOINTS_COOLDOWN_MS;
        prefs(c).edit().putLong(COOLDOWN_PREFIX + model, until).apply();
        return until;
    }
    static long modelCooldownUntil(Context c, String model) {
        if (model == null) return 0;
        long until = prefs(c).getLong(COOLDOWN_PREFIX + model, 0);
        return until > System.currentTimeMillis() ? until : 0;
    }
    static void clearModelCooldown(Context c, String model) {
        if (model != null) prefs(c).edit().remove(COOLDOWN_PREFIX + model).apply();
    }

    static String modelName(Context c) {
        String m = activeModel(c);
        return m.isEmpty() ? Lang.of(c).getString(R.string.model_auto) : m.substring(m.lastIndexOf('/') + 1);
    }

    // ------------------------------------------------------------ persona

    /** The selected response style, including legacy choices from earlier versions. */
    static String persona(Context c) {
        return Persona.valid(prefs(c).getString("persona", ""));
    }

    static void setPersona(Context c, String name) {
        prefs(c).edit().putString("persona", Persona.valid(name)).apply();
    }

    /** Custom text is stored per built-in ID; changing personas never replaces chat data. */
    static String personaStyle(Context c, String persona) {
        String id = Persona.valid(persona);
        return prefs(c).getString("persona_style_" + (id.isEmpty() ? "termant" : id), "");
    }

    static void setPersonaStyle(Context c, String persona, String text) {
        String id = Persona.valid(persona);
        String value = text == null ? "" : text.trim();
        if (value.length() > 500) value = value.substring(0, 500);
        prefs(c).edit().putString("persona_style_" + (id.isEmpty() ? "termant" : id), value).apply();
    }

    // ------------------------------------------------------------ the user's name

    /** What the agent may call the user; the capsule's full view shows it too. */
    static String userName(Context c) {
        return prefs(c).getString("user_name", "").trim();
    }

    static void setUserName(Context c, String name) {
        prefs(c).edit().putString("user_name", name == null ? "" : name.trim()).apply();
    }

    // ------------------------------------------------------------ the speaking voice

    /**
     * The voice that reads the replies aloud: the line's own Gemini voice.
     * It changes nothing that is said, only the mouth that says it.
     */
    static String voice(Context c) {
        return "gemini";
    }

    /** How fast the voice speaks: 0.8 to 1.5, the phone's own default is 1.0. */
    static float ttsRate(Context c) {
        float rate = prefs(c).getFloat("tts_rate", 1.1f);
        if (rate < 0.8f) rate = 0.8f;
        if (rate > 1.5f) rate = 1.5f;
        return rate;
    }

    static void setTtsRate(Context c, float rate) {
        prefs(c).edit().putFloat("tts_rate", rate).apply();
    }

    /** Whether every finished reply of the agent is read aloud, in the voice. */
    static boolean personaVoiceMuted(Context c, String persona) {
        return prefs(c).getBoolean("persona_voice_muted:" + (persona == null ? "" : persona), false);
    }
    static void setPersonaVoiceMuted(Context c, String persona, boolean muted) {
        prefs(c).edit().putBoolean("persona_voice_muted:" + (persona == null ? "" : persona), muted).apply();
    }

    static boolean speakReplies(Context c) {
        return prefs(c).getBoolean("speak_replies", false);
    }

    static void setSpeakReplies(Context c, boolean on) {
        prefs(c).edit().putBoolean("speak_replies", on).apply();
    }

    // ------------------------------------------------------------ screen control's limits

    /**
     * The apps screen control shall not read or touch: the money and the keys
     * stay the user's own. Banks, payment apps and password managers, by name.
     */
    static final String[] DEFAULT_SCREEN_BLOCKED = {
            "com.sbi.mobile",
            "com.hdfcbank.hdfcbank",
            "com.icicibank",
            "com.axisbank.mobile",
            "com.kotak.kotakmobile",
            "com.one97.paytm",
            "com.google.android.apps.nbu.paisa",
            "com.phonepe",
            "com.amazon.ikaa.android",
            "com.agilebits.onepassword6",
            "com.dashlane",
            "com.x8bit.bitwarden",
    };

    /**
     * What screen control is refused: one package per line. An empty list means
     * nothing is refused; the phone's list is remembered only once it is changed.
     */
    static List<String> screenBlocked(Context c) {
        String all = prefs(c).getString("screen_blocked", null);
        if (all == null) return new ArrayList<>(Arrays.asList(DEFAULT_SCREEN_BLOCKED));
        List<String> out = new ArrayList<>();
        for (String one : all.split("\n")) if (!one.trim().isEmpty()) out.add(one.trim());
        return out;
    }

    static void setScreenBlocked(Context c, List<String> packages) {
        StringBuilder b = new StringBuilder();
        for (String p : packages) {
            p = p.trim();
            if (!p.isEmpty() && b.indexOf(p) < 0) b.append(b.length() > 0 ? "\n" : "").append(p);
        }
        prefs(c).edit().putString("screen_blocked", b.toString()).apply();
    }

    // ------------------------------------------------------------ the local model's appetite

    /** The context windows the local model can be asked for, from the small and quick to the long. */
    static final int[] LOCAL_CTX = {2048, 4096, 8192, 16384};

    /** How much room the local model's answers get; the bigger it is, the slower it starts and the more it eats. */
    static int localCtx(Context c) {
        int v = prefs(c).getInt("local_ctx", 16384);
        for (int k : LOCAL_CTX) if (v == k) return v;
        return 16384;
    }

    static void setLocalCtx(Context c, int v) {
        for (int k : LOCAL_CTX) if (v == k) prefs(c).edit().putInt("local_ctx", v).apply();
    }

    /** How many minutes the kept OpenCode server waits for the next message before it goes away (1 to 120). */
    static int serverIdleMin(Context c) {
        int m = prefs(c).getInt("server_idle", 15);
        if (m < 1) return 1;
        if (m > 120) return 120;
        return m;
    }

    static void setServerIdleMin(Context c, int m) {
        if (m < 1) m = 1;
        if (m > 120) m = 120;
        prefs(c).edit().putInt("server_idle", m).apply();
    }

    // ------------------------------------------------------------ the chat mode

    /**
     * The mode the chat works in: "chat" (a plain chat), "builder" (make an app,
     * a website, a game), "agent" (do a job on the phone) or "pipeline" (run a
     * project, step by step). It changes how the work is shaped, never what the
     * agent may do.
     */
    static String chatMode(Context c) {
        String mode = prefs(c).getString("chat_mode", "chat");
        switch (mode) {
            case "builder":
            case "agent":
            case "pipeline":
                return mode;
            default:
                return "chat";
        }
    }

    static void setChatMode(Context c, String mode) {
        prefs(c).edit().putString("chat_mode", mode).apply();
    }

    // ------------------------------------------------------------ the live call

    // ------------------------------------------------------------ auto-switch

    static boolean autoSwitch(Context c) {
        return prefs(c).getBoolean("auto_switch", true);
    }

    static void setAutoSwitch(Context c, boolean on) {
        prefs(c).edit().putBoolean("auto_switch", on).apply();
    }

    /**
     * How long one model may keep saying "retrying" before the line moves on
     * to the next provider (or the turn ends with a word, not a raw error).
     */
    static long retryTimeoutMs(Context c) {
        return Math.max(3, prefs(c).getInt("retry_timeout", 9)) * 1000L;
    }

    static void setRetryTimeoutSeconds(Context c, int seconds) {
        prefs(c).edit().putInt("retry_timeout", Math.max(3, Math.min(60, seconds))).apply();
    }

    // ------------------------------------------------------------ the dynamic capsule

    /** The little pill in the status bar, centred on the camera: on by default. */
    static boolean capsule(Context c) {
        return prefs(c).getBoolean("capsule", true);
    }

    static void setCapsule(Context c, boolean on) {
        prefs(c).edit().putBoolean("capsule", on).apply();
    }

    /** Ask the user before the agent runs a command that destroys things. */
    static boolean approvals(Context c) {
        return prefs(c).getBoolean("approvals", true);
    }

    static void setApprovals(Context c, boolean on) {
        prefs(c).edit().putBoolean("approvals", on).apply();
    }

    /** Times the kept server was started again after it had gone wrong. */
    static int restarts(Context c) {
        return prefs(c).getInt("restarts", 0);
    }

    static void setRestarts(Context c, int n) {
        prefs(c).edit().putInt("restarts", n).apply();
    }

    /** Whether the agent waits for the words "hey Termant" in the background. */
    static int hotwordSensitivity(Context c) { return Math.max(0, Math.min(2, prefs(c).getInt("hotword_sensitivity", 1))); }
    static void setHotwordSensitivity(Context c, int level) { prefs(c).edit().putInt("hotword_sensitivity", Math.max(0, Math.min(2, level))).apply(); }
    static double hotwordThreshold(Context c) { int level = hotwordSensitivity(c); return level == 0 ? 0.02 : level == 2 ? 0.006 : 0.01; }
    static boolean offlineWake(Context c) { return prefs(c).getBoolean("offline_wake", false); }
    static void setOfflineWake(Context c, boolean on) { prefs(c).edit().putBoolean("offline_wake", on).apply(); }
    static java.util.LinkedHashMap<String, String> hotwordPhrases(Context c) {
        String[][] defaults = {{"termant", "Hey Termant"}, {"jarvis", "Hey Jarvis"}, {"friday", "Hey Friday"},
                {"ultron", "Hey Ultron"}, {"miss_minute", "Hey Miss Minute"}};
        java.util.LinkedHashMap<String, String> result = new java.util.LinkedHashMap<>();
        for (String[] entry : defaults) result.put(entry[0], prefs(c).getString("hotword_phrase:" + entry[0], entry[1]));
        return result;
    }
    static void setHotwordPhrase(Context c, String persona, String phrase) {
        if (!hotwordPhrases(c).containsKey(persona)) throw new IllegalArgumentException("persona");
        prefs(c).edit().putString("hotword_phrase:" + persona, phrase.trim()).apply();
    }
    static boolean wakeWord(Context c) {
        return prefs(c).getBoolean("wake_word", false);
    }

    static void setWakeWord(Context c, boolean on) {
        prefs(c).edit().putBoolean("wake_word", on).apply();
    }

    /** Use the shared offline multilingual speech model for normal Termant voice input. */
    static boolean nemotronVoice(Context c) {
        return false;
    }

    static void setNemotronVoice(Context c, boolean on) {
        prefs(c).edit().putBoolean("nemotron_voice", on).apply();
    }

    static boolean removedModel(String model) {
        if (model == null) return true;
        String m = model.toLowerCase(java.util.Locale.ROOT);
        return m.equals(LOCAL_MODEL_ID.toLowerCase(java.util.Locale.ROOT))
                || m.contains("nemotron-3-ultra") || m.contains("nemotron-ultra");
    }

    /** Only explicitly known free endpoints qualify as automatic backups. */
    static boolean isFree(String model) {
        if (model == null || removedModel(model)) return false;
        return model.equals("opencode/big-pickle")
                || (model.startsWith("opencode/") && model.endsWith("-free"))
                || (model.startsWith("openrouter/") && model.endsWith(":free"));
    }

    /** Backup models the user picked; empty means "all free models". */
    static List<String> chosenBackups(Context c) {
        String all = prefs(c).getString("backups", "");
        return all.isEmpty() ? new ArrayList<String>() : new ArrayList<>(Arrays.asList(all.split("\n")));
    }

    static void setBackups(Context c, List<String> models) {
        StringBuilder b = new StringBuilder();
        for (String m : models) b.append(b.length() > 0 ? "\n" : "").append(m);
        prefs(c).edit().putString("backups", b.toString()).apply();
    }

    /** Models to try for one message, in order: the active one, then the backups. */
    static List<String> attempts(Context c) {
        String first = activeModel(c);
        // With a key saved, OpenCode's own choice could be a model that costs
        // money; "Automatic" must stay free, so name the free default.
        if (first.isEmpty()) first = KNOWN_FREE[0];
        List<String> known = cachedModels(c);
        List<String> gone = forgottenModels(c);
        known.removeAll(gone);
        java.util.Map<String, String> keys = keys(c);
        if (keys.containsKey("OPENROUTER_API_KEY")) {
            known.add("openrouter/recursive/flint-v1.1:free");
            known.add("openrouter/baidu/ernie-5.5-flash-preview:free");
        }
        known.removeAll(gone);
        java.util.List<String> allowed = new ArrayList<>();
        for (String m : known) if (isFree(m) && (!m.startsWith("openrouter/")
                || keys.containsKey("OPENROUTER_API_KEY"))) allowed.add(m);
        java.util.List<String> chosen = chosenBackups(c);
        chosen.retainAll(allowed);
        java.util.Set<String> cooling = new java.util.HashSet<>();
        if (modelCooldownUntil(c, first) > 0) cooling.add(first);
        for (String m : allowed) if (modelCooldownUntil(c, m) > 0) cooling.add(m);
        return order(first, autoSwitch(c), chosen, allowed, freeLimitUntil(c) > 0, gone, false, cooling);
    }

    /**
     * The order itself, kept apart from the stored settings so that it can be
     * checked on its own. "chosen" are the backups the user ticked, "known"
     * every model OpenCode listed; freeUsedUp says that OpenCode's free
     * allowance is known to be used up right now.
     */
    static List<String> order(String first, boolean autoSwitch, List<String> chosen, List<String> known,
            boolean freeUsedUp) {
        return order(first, autoSwitch, chosen, known, freeUsedUp, new ArrayList<String>(), false);
    }

    static List<String> order(String first, boolean autoSwitch, List<String> chosen, List<String> known,
            boolean freeUsedUp, List<String> gone, boolean keys) {
        return order(first, autoSwitch, chosen, known, freeUsedUp, gone, keys, java.util.Collections.emptySet());
    }

    static List<String> order(String first, boolean autoSwitch, List<String> chosen, List<String> known,
            boolean freeUsedUp, List<String> gone, boolean keys, java.util.Set<String> cooling) {
        List<String> all = new ArrayList<>();
        all.add(first);
        if (!autoSwitch) return all;
        List<String> backups = new ArrayList<>();
        for (String m : chosen) if (isFree(m)) backups.add(m);
        if (backups.isEmpty()) {
            List<String> free = new ArrayList<>();
            for (String m : known) if (isFree(m)) free.add(m);
            if (free.isEmpty()) {
                // the seed list: what has proven dead stays out of it
                for (String m : KNOWN_FREE) if (!gone.contains(m)) free.add(m);
            }
            // "Automatic" most likely means this one already, so it goes last
            if (first.isEmpty() && free.remove("opencode/big-pickle")) free.add("opencode/big-pickle");
            backups = mixed(free);

        }
        for (String m : backups) if (isFree(m) && !all.contains(m)) all.add(m);
        if (freeUsedUp) {
            // Do not start with models that are known to refuse: the others go first.
            List<String> usable = new ArrayList<>(), waiting = new ArrayList<>();
            for (String m : all) (onFreeAllowance(m) ? waiting : usable).add(m);
            all.clear();
            all.addAll(usable);
            all.addAll(waiting);
        }
        // Filter before the attempt cap so later configured backups remain reachable.
        all.removeAll(cooling);
        List<String> order = new ArrayList<>(all.subList(0, Math.min(MAX_ATTEMPTS, all.size())));
        // OpenCode's free models stop together, so keep one model of another service within reach.
        boolean elsewhere = false;
        for (String m : order) elsewhere |= !onFreeAllowance(m);
        if (!elsewhere) {
            for (String m : all.subList(order.size(), all.size())) {
                if (onFreeAllowance(m)) continue;
                order.set(order.size() - 1, m);
                break;
            }
        }
        // An OpenRouter account refusal cannot be fixed by another OpenRouter
        // model. Keep one explicitly eligible alternative within the cap.
        boolean otherProvider = false;
        for (String m : order) otherProvider |= !m.startsWith("openrouter/");
        if (!order.isEmpty() && !otherProvider) {
            for (String m : all.subList(order.size(), all.size())) {
                if (m.startsWith("openrouter/")) continue;
                order.set(order.size() - 1, m);
                break;
            }
        }
        return order;
    }

    /** The same models, taking one of each service in turn ("opencode/x", "openrouter/y", "opencode/z", ...). */
    private static List<String> mixed(List<String> models) {
        Map<String, List<String>> byService = new LinkedHashMap<>();
        for (String m : models) {
            String service = m.contains("/") ? m.substring(0, m.indexOf('/')) : "";
            if (!byService.containsKey(service)) byService.put(service, new ArrayList<String>());
            byService.get(service).add(m);
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; out.size() < models.size(); i++) {
            for (List<String> of : byService.values()) if (i < of.size()) out.add(of.get(i));
        }
        return out;
    }

    // ------------------------------------------------------------ OpenCode's free allowance

    /** OpenCode's refusal does not always say when free use comes back; then look again after this long. */
    static final long FREE_LIMIT_GUESS_MS = 60 * 60 * 1000;
    private static final long FREE_LIMIT_MAX_MS = 45L * 24 * 60 * 60 * 1000;

    /**
     * Whether a model runs on OpenCode's free allowance: its own models, and
     * "" which lets OpenCode choose one of them. That allowance is counted
     * per network, so when one of these models refuses, all of them do.
     */
    static boolean onFreeAllowance(String model) {
        return model.isEmpty() || model.startsWith("opencode/");
    }

    /** Until when OpenCode's free allowance is known to be used up; 0 when it is not. */
    static long freeLimitUntil(Context c) {
        long until = prefs(c).getLong("free_limit_until", 0);
        return until > System.currentTimeMillis() ? until : 0;
    }

    /** Remembers that OpenCode refused free use; "until" is 0 when it did not say for how long. */
    static long setFreeLimitUntil(Context c, long until) {
        long now = System.currentTimeMillis();
        if (until <= now || until - now > FREE_LIMIT_MAX_MS) until = now + FREE_LIMIT_GUESS_MS;
        prefs(c).edit().putLong("free_limit_until", until).apply();
        return until;
    }

    /** When the free allowance is used up: take the message to the user's own keys (on), or wait it out (off). */
    static boolean keysOnFreeLimit(Context c) {
        return prefs(c).getBoolean("keys_on_free_limit", true);
    }

    static void setKeysOnFreeLimit(Context c, boolean on) {
        prefs(c).edit().putBoolean("keys_on_free_limit", on).apply();
    }

    static List<String> cachedModels(Context c) {
        String all = prefs(c).getString("models", "");
        List<String> out = all.isEmpty() ? new ArrayList<String>() : new ArrayList<>(Arrays.asList(all.split("\n")));
        for (java.util.Iterator<String> it = out.iterator(); it.hasNext();) if (removedModel(it.next())) it.remove();
        return out;
    }

    static void setCachedModels(Context c, List<String> models) {
        StringBuilder b = new StringBuilder();
        for (String m : models) b.append(b.length() > 0 ? "\n" : "").append(m);
        // a fresh list is a fresh world: what was forgotten may be back
        prefs(c).edit().putString("models", b.toString()).remove("forgotten_models").apply();
    }

    /** Models that said "not found" when tried: kept out of the line until a fresh list is fetched. */
    static List<String> forgottenModels(Context c) {
        String all = prefs(c).getString("forgotten_models", "");
        return all.isEmpty() ? new ArrayList<String>() : new ArrayList<>(Arrays.asList(all.split("\n")));
    }

    /** One less model in the line: it does not exist under this name. */
    static void forgetModel(Context c, String model) {
        if (model.isEmpty() || model.equals(LOCAL_MODEL_ID)) return;
        List<String> gone = forgottenModels(c);
        if (gone.contains(model)) return;
        gone.add(model);
        StringBuilder b = new StringBuilder();
        for (String m : gone) b.append(b.length() > 0 ? "\n" : "").append(m);
        prefs(c).edit().putString("forgotten_models", b.toString()).apply();
    }

    /** The chat whose message OpenCode handled last; only that one can be resumed with "--continue". */
    static String lastChat(Context c) {
        return prefs(c).getString("last_chat", "");
    }

    static void setLastChat(Context c, String id) {
        prefs(c).edit().putString("last_chat", id).apply();
    }

    // ------------------------------------------------------------ workspace

    /** Folder inside Ubuntu where the agent reads, writes and runs files. */
    static String workspace(Context c) {
        return prefs(c).getString("workspace", DEFAULT_WORKSPACE);
    }

    static void setWorkspace(Context c, String path) {
        prefs(c).edit().putString("workspace", path).apply();
    }

    static String workspaceName(Context c) {
        String w = workspace(c);
        return w.startsWith("/root/") ? "~/" + w.substring(6) : w;
    }

    /** Folders that can be chosen: the ones in Ubuntu's home, and phone storage if allowed. */
    static List<String> workspaces(Context c) {
        List<String> found = new ArrayList<>();
        File[] dirs = new File(Ubuntu.rootfs(c), "root").listFiles();
        if (dirs != null) {
            for (File d : dirs) {
                if (d.isDirectory() && !d.getName().startsWith(".")) found.add("/root/" + d.getName());
            }
        }
        if (!found.contains(DEFAULT_WORKSPACE)) found.add(DEFAULT_WORKSPACE);
        Collections.sort(found);
        if (Ubuntu.hasStorageAccess(c)) found.add("/sdcard");
        return found;
    }

    // ------------------------------------------------------------ API keys

    /** Environment variable name to key. */
    static Map<String, String> keys(Context c) {
        Map<String, String> keys = new LinkedHashMap<>();
        File f = new File(Ubuntu.rootfs(c), KEYS_FILE.substring(1));
        if (!f.isFile()) return keys;
        try (BufferedReader in = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = in.readLine()) != null) {
                Matcher m = KEY_LINE.matcher(line);
                if (m.matches()) keys.put(m.group(1), m.group(2));
            }
        } catch (IOException e) {
            // unreadable: treated as no keys
        }
        return keys;
    }

    /** Whether a key of a model service is saved (the file also holds GitHub and search keys). */
    static boolean hasModelKey(Context c) {
        Map<String, String> keys = keys(c);
        for (String[] provider : PROVIDERS) if (keys.containsKey(provider[1])) return true;
        return false;
    }

    /** Saves a key, or removes it when value is empty. Returns false if the key has characters a key never has. */
    static boolean setKey(Context c, String name, String value) throws IOException {
        Map<String, String> one = new LinkedHashMap<>();
        one.put(name, value);
        return setKeys(c, one);
    }

    /**
     * A pasted key, the way it is saved: trimmed, without the quotes a paste
     * may bring with it, and without the line breaks and other white space a
     * key never has. What is left must still pass the test in setKeys, or the
     * save is refused.
     */
    static String cleanKey(String value) {
        if (value == null) return "";
        String out = value.trim();
        while (out.length() >= 2 && (out.startsWith("\"") && out.endsWith("\"")
                || out.startsWith("'") && out.endsWith("'"))) {
            out = out.substring(1, out.length() - 1).trim();
        }
        out = out.replaceAll("[\\s\\x00-\\x1f\\x7f]", "");
        return out;
    }

    /** Saves several values at once; an empty value removes that name. */
    static boolean setKeys(Context c, Map<String, String> changes) throws IOException {
        Map<String, String> keys = keys(c);
        for (Map.Entry<String, String> change : changes.entrySet()) {
            String value = cleanKey(change.getValue());
            if (!value.matches("[\\x21-\\x7e]*") || value.contains("'")) return false;
            if (value.isEmpty()) keys.remove(change.getKey());
            else keys.put(change.getKey(), value);
        }
        StringBuilder b = new StringBuilder("# Written by Termant's settings screen.\n");
        for (Map.Entry<String, String> e : keys.entrySet()) {
            b.append("export ").append(e.getKey()).append("='").append(e.getValue()).append("'\n");
        }
        File f = new File(Ubuntu.rootfs(c), KEYS_FILE.substring(1));
        Installer.write(f, b.toString());
        try {
            Os.chmod(f.getPath(), 0600);
        } catch (Exception e) {
            throw new IOException(e.getMessage());
        }
        // a key changes which models exist
        prefs(c).edit().remove("models").apply();
        return true;
    }

    /**
     * Where a key proves itself, for the Test button: the address, and how the
     * key goes with it — "bearer" (Authorization header), "anthropic" (its own
     * headers) or "query" (the ?key= the Gemini line takes).
     */
    static String[] keyCheck(String env) {
        switch (env) {
            case "ANTHROPIC_API_KEY":
                return new String[]{"https://api.anthropic.com/v1/models", "anthropic"};
            case "GOOGLE_GENERATIVE_AI_API_KEY":
                return new String[]{"https://generativelanguage.googleapis.com/v1beta/models", "query"};
            case "OPENROUTER_API_KEY":
                return new String[]{"https://openrouter.ai/api/v1/key", "bearer"};
            case "GROQ_API_KEY":
                return new String[]{"https://api.groq.com/openai/v1/models", "bearer"};
            case "DEEPSEEK_API_KEY":
                return new String[]{"https://api.deepseek.com/models", "bearer"};
            case "CEREBRAS_API_KEY":
                return new String[]{"https://api.cerebras.ai/v1/models", "bearer"};
            case "MISTRAL_API_KEY":
                return new String[]{"https://api.mistral.ai/v1/models", "bearer"};
            case "OPENAI_API_KEY":
            default:
                return new String[]{"https://api.openai.com/v1/models", "bearer"};
        }
    }

    // ------------------------------------------------------------ GitHub

    /** The account name of the saved GitHub token; "" when none is saved, "?" when it could not be checked. */
    static String githubUser(Context c) {
        Map<String, String> keys = keys(c);
        if (!keys.containsKey(GITHUB_KEY)) return "";
        String user = keys.get(GITHUB_USER);
        return user == null ? "?" : user;
    }

    /** Saves the token with the account it belongs to (login may be empty if unknown); an empty token signs out. */
    static boolean setGithub(Context c, String token, String login, String email) throws IOException {
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put(GITHUB_KEY, token);
        changes.put(GITHUB_USER, token.isEmpty() ? "" : login);
        changes.put(GITHUB_EMAIL, token.isEmpty() ? "" : email);
        return setKeys(c, changes);
    }

    // ------------------------------------------------------------ web search

    static boolean webSearch(Context c) {
        return prefs(c).getBoolean("web_search", true);
    }

    static void setWebSearch(Context c, boolean on) {
        prefs(c).edit().putBoolean("web_search", on).apply();
    }

    // ------------------------------------------------------------ fast answers

    /** Whether a plain question may go straight to the model: "auto" (default), "on" or "off". */
    static String fast(Context c) {
        String mode = prefs(c).getString("fast", "auto");
        if (mode.equals("on") || mode.equals("off")) return mode;
        return "auto";
    }

    static void setFast(Context c, String mode) {
        prefs(c).edit().putString("fast", mode).apply();
    }

    /** The search service in use: one the user has a key for, else Exa, which works without one. */
    static String searchProvider(Context c) {
        Map<String, String> keys = keys(c);
        for (String[] service : SEARCH_KEYS) if (keys.containsKey(service[1])) return service[2];
        return "exa";
    }

    // ------------------------------------------------------------ MCP servers

    /** Name to command, for the MCP servers OpenCode may connect to as tools. */
    static Map<String, String> mcpServers(Context c) {
        try {
            JSONObject o = new JSONObject(prefs(c).getString("mcp_servers", "{}"));
            Map<String, String> servers = new LinkedHashMap<>();
            java.util.Iterator<String> names = o.keys();
            while (names.hasNext()) {
                String name = names.next();
                servers.put(name, o.getString(name));
            }
            return servers;
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    static void setMcpServers(Context c, Map<String, String> servers) {
        JSONObject o = new JSONObject();
        for (Map.Entry<String, String> e : servers.entrySet()) {
            try { o.put(e.getKey(), e.getValue()); } catch (Exception ignored) {}
        }
        prefs(c).edit().putString("mcp_servers", o.toString()).apply();
    }

    /** Writes opencode.jsonc (the phone-control permissions, web search and the
     *  user's MCP servers) into Ubuntu's OpenCode config dir, so the agent picks the MCP
     *  servers up on its next run. A no-op until Ubuntu is installed. */
    static void writeOpencodeConfig(Context c) {
        try {
            File root = Ubuntu.rootfs(c);
            File dir = new File(root, "root/.config/opencode");
            dir.mkdirs();
            File conf = new File(dir, "opencode.jsonc");
            JSONObject o = new JSONObject();
            o.put("$schema", "https://opencode.ai/config.json");
            // phone controls never ask first, also in the terminal's agent
            JSONArray perms = new JSONArray();
            perms.put(new JSONObject().put("action", "shell").put("resource", "phone *").put("effect", "allow"));
            perms.put(new JSONObject().put("action", "shell").put("resource", "date *").put("effect", "allow"));
            perms.put(new JSONObject().put("action", "shell").put("resource", "learn *").put("effect", "allow"));
            perms.put(new JSONObject().put("action", "shell").put("resource", "team *").put("effect", "allow"));
            for (String tool : KIT_TOOLS) {
                perms.put(new JSONObject().put("action", "shell").put("resource", tool + " *").put("effect", "allow"));
            }
            // Never, whoever asks (helpers too): wiping the phone's storage or the system. Deleting
            // the user's files goes through `safe rm`, which keeps them and asks before a folder.
            for (String never : NEVER) {
                perms.put(new JSONObject().put("action", "shell").put("resource", never).put("effect", "deny"));
            }
            // What the agent learned in earlier chats (notes, own tools); "learn refresh" writes the file.
            o.put("instructions", new JSONArray().put(LEARNED_FILE));
            // Without a search service named here OpenCode asks which one to use, and in a chat nobody can answer.
            if (webSearch(c)) {
                perms.put(new JSONObject().put("action", "websearch").put("resource", "*").put("effect", "allow"));
                perms.put(new JSONObject().put("action", "webfetch").put("resource", "*").put("effect", "allow"));
                o.put("websearch", new JSONObject().put("provider", searchProvider(c)));
            } else {
                o.put("websearch", false);
            }
            o.put("permissions", perms);
            JSONObject servers = new JSONObject();
            for (Map.Entry<String, String> e : mcpServers(c).entrySet()) {
                // the command line as typed, run by the shell so that quotes and pipes work
                JSONObject s = new JSONObject();
                s.put("type", "local");
                s.put("command", new JSONArray().put("/bin/bash").put("-lc").put(e.getValue()));
                // "npx -y ..." downloads the server on its first start
                s.put("timeout", new JSONObject().put("startup", 120000));
                servers.put(e.getKey(), s);
            }
            if (servers.length() > 0) o.put("mcp", new JSONObject().put("servers", servers));
            // The model that runs on the phone itself: OpenCode reaches it through the loopback
            // the service keeps the server on (see LocalModel). Written only once it is there,
            // so a chat that is not for it never waits for a dead server.
            if (LocalModel.isReady(c)) o.put("provider", new JSONObject().put("local", LocalModel.opencodeProvider()));
            Installer.write(conf, o.toString(2) + "\n");
            try { Os.chmod(conf.getPath(), 0644); } catch (Exception ignored) {}
        } catch (Exception e) {
            // Ubuntu not installed yet: the first agent run copies the template instead
            Log.e("Termant", "cannot write MCP config", e);
        }
    }
}
