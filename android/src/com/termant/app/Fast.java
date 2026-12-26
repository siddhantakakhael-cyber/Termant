package com.termant.app;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fast answers: a plain question goes straight to the model, streaming,
 * without starting Ubuntu or the agent — the words begin sooner, and the
 * first message does not pay for a download. Anything that needs hands
 * (a command, the screen, the phone) is not fast-eligible, and any stumble
 * on the fast path falls back to the agent, which is the sure way.
 *
 * Plain JDK on purpose: the CI harness runs this same class on the host,
 * and the APK runs it on the phone; the two must agree.
 */
final class Fast {

    private Fast() {
    }

    static final String MODEL = "gemini-2.5-flash";
    static final int CONNECT_LIMIT_MS = 8000;
    static final int READ_LIMIT_MS = 45000;

    /** What the user's stored key is called in the file OpenCode reads too. */
    static final String KEY_NAME = "GOOGLE_GENERATIVE_AI_API_KEY";

    /**
     * The smells of work (the same list as Termant on the PC): a message
     * with any of these wants the agent's hands, not a quick word. English
     * and Hinglish; a false "work" smell is safe (the agent answers too,
     * just slower) — a missed one is not (a quick word cannot do work),
     * so the list errs wide.
     */
    static final Pattern WORK = Pattern.compile(
            "\\b(run|pc|exec(?:ute)?|bash|powershell|cmd|terminal|console|notepad|calc(?:ulator)?|excel|word|powerpoint|ppt|pdf"
                    + "|file|files|folder|screenshot|screen|picture|photo|image|drawing?|web(?: site|page| search)?|browser|tab|window"
                    + "|download|install|save|create|make|build|write|edit(?:ing)?|delete|remove|rename|move|copy|paste|open|close"
                    + "|launch|start|stop|kill|alarm|timer|rule|note|notes|diary|skill|skills|team|helper|helpers|search|find|show"
                    + "|list|read|check|status|weather|news|price|updated?|translate?)\\b"
                    + "|\\.(txt|md|json|csv|png|jpe?g|gif|docx?|xlsx?|pptx?|pdf|html|js|py|ps1)\\b"
                    + "|\\b(banane?|banao|banado|banai|banaiye|likhne?|likho|likha|padhne?|padho|padha|kholne?|kholo|khol|dikhane?"
                    + "|dikhao|hatao|chalne?|chalo|bhejne?|bhejo|sunao)\\b",
            Pattern.CASE_INSENSITIVE);

    /** A direct command line, in any mode: never a question. */
    static final Pattern COMMAND = Pattern.compile("^(run|pc)\\b", Pattern.CASE_INSENSITIVE);

    /** A @name points at a learned skill: only the agent can read it, never the fast road. */
    static final Pattern SKILL_AT = Pattern.compile("(^|\\s)@[a-z0-9-]");

    // A no-tools model cannot reliably tell whether it should act, especially in
    // Hinglish and follow-ups. Only self-contained, bounded small talk takes that
    // path, alongside a narrow set of self-contained knowledge questions.
    private static final Pattern CASUAL = Pattern.compile(
            "^(?:hi|hello|hey|namaste|नमस्ते|good morning|good evening|thanks|thank you|shukriya|धन्यवाद"
                    + "|how are you|hello,? how are you|kya haal hai|bhai,? kya haal hai)[\\s!?.]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern EXTRA_CASUAL = Pattern.compile(
            "^(?:who are you|aap kaise ho|tum kaise ho|kaise ho)[\\s!?.]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // A small, explicit set of single-topic knowledge questions. No tools,
    // personal history, current data, or instructions can be inferred here.
    private static final Pattern KNOWLEDGE = Pattern.compile(
            "^(?:(?:what is|what are|explain) [\\p{L}\\p{M}\\p{N} -]{2,60}"
                    + "|[\\p{L}\\p{M}\\p{N} -]{2,60} kya (?:hai|hota hai|hoti hai)"
                    + "|[\\p{L}\\p{M}\\p{N} -]{2,60} क्या (?:है|होता है|होती है))[?.!]*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NOT_SELF_CONTAINED = Pattern.compile(
            "\\b(?:my|mine|me|our|your|this|that|these|those|it|its|today|tomorrow|yesterday|current|latest|now"
                    + "|recent|live|date|time|news|weather|price|balance|account|message|contact|password|otp|phone|settings|screen|app|apps"
                    + "|and|then|also|send|post|buy|book|pay|call|turn|click|tap|swipe|use|change|set|enable|disable"
                    + "|mera|meri|mere|mujhe|apna|apni|aaj|abhi|kal|iska|uska|yeh|wo|aur|phir|karo|karna|kar|bhejo|kholo)\\b"
                    + "|मेरा|मेरी|मेरे|मुझे|अपना|अपनी|आज|अभी|कल|इसका|उसका|यह|वह|और|फिर|करो|भेजो|खोलो|बंद|चालू|क्लिक|टैप",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** May this message take the fast path? mode: "auto" (default), "on", "off". */
    static boolean eligible(String text, String mode) {
        if ("off".equals(mode)) return false;
        String t = text == null ? "" : text.trim();
        if (t.isEmpty() || t.length() > 200 || COMMAND.matcher(t).find() || SKILL_AT.matcher(t).find()) return false;
        if (CASUAL.matcher(t).matches() || ("on".equals(mode) && EXTRA_CASUAL.matcher(t).matches())) return true;
        return KNOWLEDGE.matcher(t).matches() && !WORK.matcher(t).find()
                && !NOT_SELF_CONTAINED.matcher(t).find();
    }

    // A conservative, partial signal for the extra no-evidence safeguard. It
    // is not an authorization policy or proof that a task did or did not run.
    private static final Pattern PHONE_CONTEXT = Pattern.compile(
            "(?:\\b(?:instagram|insta|whatsapp|youtube|facebook|telegram|reels?|phone|app|apps|screen|settings|camera|gallery"
                    + "|torch|flashlight|screen[ -]?timeout|digital[ -]?watch)\\b"
                    + "|इंस्टाग्राम|व्हाट्सएप|यूट्यूब|फोन|स्क्रीन|ऐप|सेटिंग|टॉर्च|फ्लैशलाइट)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern PHONE_ACTION = Pattern.compile(
            "(?:\\b(?:open|launch|tap|click|scroll|swipe|play|watch|send|close|return|back|go|start|stop|turn|switch|set|type|search"
                    + "|khol[a-z]*|chala[a-z]*|bhej[a-z]*|dikha[a-z]*|laga[a-z]*|dab[a-z]*|wapas|rakho|karo|karna|kar|jao)\\b"
                    + "|खोल|चलाओ|चलाकर|भेज|दिखा|लगाओ|लगाकर|वापस|जाओ|करो|दबाओ|स्क्रॉल|टैप|बंद|चालू|रखो)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern PHONE_NONACTION = Pattern.compile(
            "(?:\\b(?:do not|don't|never|not|mat|nahi|nahin|kaise|how to|how do|what is)\\b|मत|नहीं|कैसे|क्या है)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern PHONE_COMMAND = Pattern.compile(
            "(?:^|[;&|\\n])\\s*(?:/[^\\s;|&]*/)?phone(?:\\s|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TORCH_TOGGLE = Pattern.compile(
            "^\\s*(?:torch|flashlight)\\s+(?:on|off)\\s*[.!]*\\s*$", Pattern.CASE_INSENSITIVE);

    static boolean phoneTask(String text) {
        String s = text == null ? "" : text;
        return !PHONE_NONACTION.matcher(s).find() && PHONE_CONTEXT.matcher(s).find()
                && (PHONE_ACTION.matcher(s).find() || TORCH_TOGGLE.matcher(s).matches());
    }

    /** An observed tool invocation is only evidence of an attempt, not success. */
    static boolean phoneAttempt(List<String> calls) {
        if (calls == null) return false;
        for (String call : calls) if (call != null && PHONE_COMMAND.matcher(call).find()) return true;
        return false;
    }

    /** Screen-agent and hands-free commands always need real tools, even if fast mode is forced on. */
    static boolean eligibleForTurn(String text, String fastMode, String chatMode, boolean handsFree) {
        return !handsFree && !"agent".equals(chatMode) && eligible(text, fastMode);
    }

    /** One line of the conversation, as the model sees it. */
    static final class Turn {
        final boolean user;
        final String text;

        Turn(boolean user, String text) {
            this.user = user;
            this.text = text == null ? "" : text;
        }
    }

    /** Where the fast words arrive: the whole answer so far, once per chunk. */
    interface Words {
        void onWords(String whole);
    }

    /**
     * The Gemini key the user has stored, read straight from the file —
     * the same file OpenCode reads — so Ubuntu does not have to start.
     */
    static String geminiKey(File keysFile) {
        if (keysFile == null || !keysFile.isFile()) return "";
        Pattern line = Pattern.compile("^export ([A-Z0-9_]+)='([^']*)'$");
        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(new FileInputStream(keysFile), StandardCharsets.UTF_8))) {
            String l;
            while ((l = in.readLine()) != null) {
                Matcher m = line.matcher(l);
                if (m.matches() && m.group(1).equals(KEY_NAME)) return m.group(2).trim();
            }
        } catch (IOException e) {
            return "";
        }
        return "";
    }

    /**
     * Ask the model straight and stream its words. Resolves true when the
     * model answered; throws on the way out otherwise, so the caller can
     * fall back to the agent. "persona" is the chat's persona, as in the
     * agent's own guide; empty for Termant as usual.
     */
    static boolean ask(String key, String persona, List<Turn> history, Words words) throws Exception {
        List<Turn> turns = tidy(history);
        if (turns.isEmpty() || !turns.get(turns.size() - 1).user) return false;
        String body = requestBody(persona, turns);

        HttpURLConnection conn = (HttpURLConnection) new URL("https://generativelanguage.googleapis.com/v1beta/models/"
                + MODEL + ":streamGenerateContent?key=" + key).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(CONNECT_LIMIT_MS);
        conn.setReadTimeout(READ_LIMIT_MS);
        conn.setDoOutput(true);
        conn.setRequestProperty("content-type", "application/json");
        OutputStream out = conn.getOutputStream();
        try {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        } finally {
            out.close();
        }
        int code = conn.getResponseCode();
        if (code != 200) {
            String err = "";
            InputStream bad = code >= 400 ? conn.getErrorStream() : null;
            if (bad != null) {
                try {
                    byte[] all = new byte[200];
                    int n = bad.read(all);
                    err = n > 0 ? new String(all, 0, n, StandardCharsets.UTF_8).trim() : "";
                } catch (IOException e) {
                    err = "";
                } finally {
                    bad.close();
                }
            }
            if (code == 429) throw new IOException(MODEL + " quota used up (429)");
            throw new IOException(MODEL + " answered HTTP " + code
                    + (err.isEmpty() ? "" : ": " + err.substring(0, Math.min(err.length(), 200))));
        }
        Ndjson stream = new Ndjson();
        BufferedReader in = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
        try {
            String l;
            while ((l = in.readLine()) != null) {
                if (stream.feed(l) && words != null) words.onWords(stream.text());
            }
        } finally {
            in.close();
            conn.disconnect();
        }
        if (stream.text().trim().isEmpty()) throw new IOException(MODEL + " sent no words");
        return true;
    }

    /** The turns the model may take along: whole, in order, at most 12. */
    static List<Turn> tidy(List<Turn> history) {
        List<Turn> turns = new ArrayList<Turn>();
        if (history != null) for (Turn t : history) {
            if (t.text.trim().isEmpty()) continue;
            turns.add(t);
        }
        if (turns.size() > 12) turns = new ArrayList<Turn>(turns.subList(turns.size() - 12, turns.size()));
        return turns;
    }

    /** The request the fast question makes, ready to post. */
    static String requestBody(String persona, List<Turn> turns) {
        StringBuilder contents = new StringBuilder();
        for (Turn t : turns) {
            if (contents.length() > 0) contents.append(',');
            contents.append("{\"role\":\"").append(t.user ? "user" : "model").append("\",\"parts\":[{\"text\":")
                    .append(json(t.text)).append("}]}");
        }
        String personaBit = persona == null || persona.isEmpty() ? "" : " " + persona;
        return "{\"contents\":[" + contents
                + "],\"systemInstruction\":{\"parts\":[{\"text\":" + json(
                "You are Termant, a helpful assistant on the user's phone." + personaBit
                        + " Answer in short plain words, in the language the user speaks, no lists unless asked."
                        + " For Hindi or Hinglish use Devanagari for Hindi and English spelling for English words;"
                        + " keep names, quoted text, URLs and code unchanged and respect requests for another script."
                        + " You cannot run commands or touch the phone here. Never pretend that you"
                        + " started, executed or completed an action. If action is needed, say you cannot"
                        + " perform it on this path.")
                + "}]}"
                + ",\"generationConfig\":{\"temperature\":0.4,\"maxOutputTokens\":1024}}";
    }

    /**
     * The model's stream: one JSON object per line, its words in
     * candidates[0].content.parts[].text. Feed a line; take the answer so far.
     */
    static final class Ndjson {
        private final StringBuilder text = new StringBuilder();

        /** Feeds one line; true when it brought new words. */
        boolean feed(String line) {
            String s = line == null ? "" : line.trim();
            if (!s.startsWith("{")) return false;
            Object o;
            try {
                o = Json.parse(s);
            } catch (RuntimeException e) {
                return false; // not a whole line after all; the next one carries on
            }
            Map<String, Object> top = map(o);
            if (top == null) return false;
            List<Object> candidates = list(top.get("candidates"));
            if (candidates == null || candidates.isEmpty()) return false;
            Map<String, Object> candidate = map(candidates.get(0));
            if (candidate == null) return false;
            Map<String, Object> content = map(candidate.get("content"));
            if (content == null) return false;
            List<Object> parts = list(content.get("parts"));
            if (parts == null) return false;
            boolean grew = false;
            for (Object p : parts) {
                Map<String, Object> part = map(p);
                if (part == null) continue;
                Object t = part.get("text");
                if (t instanceof String) {
                    text.append((String) t);
                    grew = true;
                }
            }
            return grew;
        }

        /** The answer so far. */
        String text() {
            return text.toString();
        }
    }

    // ------------------------------------------------------------ the JSON

    /**
     * A small JSON reader, just the shape the model writes: objects, arrays,
     * strings, numbers, true, false, null. No external library, so this
     * class stays plain JDK.
     */
    static final class Json {
        private final String s;
        private int i;

        private Json(String s) {
            this.s = s;
        }

        static Object parse(String s) {
            if (s == null || s.trim().isEmpty()) throw new IllegalArgumentException("empty");
            Json j = new Json(s);
            Object v = j.value();
            j.ws();
            if (j.i != s.length()) throw new IllegalArgumentException("trailing");
            return v;
        }

        private void ws() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        private Object value() {
            ws();
            if (i >= s.length()) throw new IllegalArgumentException("empty");
            char c = s.charAt(i);
            if (c == '{') return object();
            if (c == '[') return array();
            if (c == '"') return string();
            if (c == 't' || c == 'f') return boolean_();
            if (c == 'n') {
                expect("null");
                return null;
            }
            return number();
        }

        private Map<String, Object> object() {
            Map<String, Object> m = new java.util.LinkedHashMap<String, Object>();
            i++; // {
            ws();
            if (peek() == '}') {
                i++;
                return m;
            }
            for (; ; ) {
                ws();
                String key = string();
                ws();
                if (peek() != ':') throw new IllegalArgumentException("wanted :");
                i++;
                m.put(key, value());
                ws();
                char c = next();
                if (c == ',') continue;
                if (c == '}') break;
                throw new IllegalArgumentException("wanted , or }");
            }
            return m;
        }

        private List<Object> array() {
            List<Object> l = new ArrayList<Object>();
            i++; // [
            ws();
            if (peek() == ']') {
                i++;
                return l;
            }
            for (; ; ) {
                l.add(value());
                ws();
                char c = next();
                if (c == ',') continue;
                if (c == ']') break;
                throw new IllegalArgumentException("wanted , or ]");
            }
            return l;
        }

        private String string() {
            if (peek() != '"') throw new IllegalArgumentException("wanted a string");
            i++;
            StringBuilder b = new StringBuilder();
            for (; ; ) {
                if (i >= s.length()) throw new IllegalArgumentException("unended string");
                char c = s.charAt(i++);
                if (c == '"') break;
                if (c == '\\') {
                    if (i >= s.length()) throw new IllegalArgumentException("unended escape");
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"': b.append('"'); break;
                        case '\\': b.append('\\'); break;
                        case '/': b.append('/'); break;
                        case 'b': b.append('\b'); break;
                        case 'f': b.append('\f'); break;
                        case 'n': b.append('\n'); break;
                        case 'r': b.append('\r'); break;
                        case 't': b.append('\t'); break;
                        case 'u':
                            if (i + 4 > s.length()) throw new IllegalArgumentException("short \\u");
                            b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                            break;
                        default:
                            throw new IllegalArgumentException("bad escape");
                    }
                } else {
                    b.append(c);
                }
            }
            return b.toString();
        }

        private Object boolean_() {
            if (s.startsWith("true", i)) {
                i += 4;
                return Boolean.TRUE;
            }
            if (s.startsWith("false", i)) {
                i += 5;
                return Boolean.FALSE;
            }
            throw new IllegalArgumentException("wanted true or false");
        }

        private Object number() {
            int start = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            if (start == i) throw new IllegalArgumentException("wanted a number");
            try {
                return Double.parseDouble(s.substring(start, i));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("bad number");
            }
        }

        private char peek() {
            if (i >= s.length()) throw new IllegalArgumentException("empty");
            return s.charAt(i);
        }

        private char next() {
            char c = peek();
            i++;
            return c;
        }

        private void expect(String word) {
            if (!s.startsWith(word, i)) throw new IllegalArgumentException("wanted " + word);
            i += word.length();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o) {
        return o instanceof List ? (List<Object>) o : null;
    }

    /** The model's own way of quoting a string, for the request body. */
    private static String json(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                case '\b': b.append("\\b"); break;
                case '\f': b.append("\\f"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }
}
