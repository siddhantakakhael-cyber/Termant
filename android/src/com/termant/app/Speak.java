package com.termant.app;

import android.content.Context;
import android.content.Intent;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The phone's own speaking voice: it reads the agent's replies aloud through
 * Android's text-to-speech, in the voice the user picked in Settings. The
 * named voices ask the engine for a voice in the right language, and the first
 * and second voices it has stand for the two names of each language; when the
 * phone has no engine at all, everything here stays quietly still.
 */
final class Speak {
    /** The names the user can pick; each speaks its own language. */
    static final String[] NAMES = {"emma", "swara", "anaya", "arav", "rohan"};

    private static final Object LOCK = new Object();
    private static Context host;
    private static TextToSpeech tts;
    private static boolean ready;
    private static String speaking = "";

    private Speak() {
    }

    /** The language the name speaks in: Emma in English, the rest in Hindi. */
    static String languageOf(String name) {
        return "emma".equals(name) ? "en-IN" : "hi-IN";
    }

    /**
     * Whether this phone has a text-to-speech engine to speak with: the phone's
     * own book of services, not the engine's own answer, which some phones
     * (and some SDKs) do not give.
     */
    static boolean available(Context c) {
        try {
            Intent i = new Intent("android.intent.action.TTS_SERVICE");
            return c.getPackageManager().queryIntentServices(i, 0).size() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Brings the engine up once; when the phone has none, this does nothing at all. */
    static void ensure(Context c) {
        host = c.getApplicationContext();
        synchronized (LOCK) {
            if (tts != null || !available(host)) return;
            try {
                tts = new TextToSpeech(host, new TextToSpeech.OnInitListener() {
                    @Override
                    public void onInit(int status) {
                        synchronized (LOCK) {
                            if (status == TextToSpeech.SUCCESS) {
                                ready = true;
                                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                                    @Override
                                    public void onStart(String id) {
                                    }

                                    @Override
                                    public void onDone(String id) {
                                        synchronized (LOCK) {
                                            if (id != null && id.equals(speaking)) speaking = "";
                                        }
                                    }

                                    @Override
                                    public void onError(String id) {
                                        synchronized (LOCK) {
                                            if (id != null && id.equals(speaking)) speaking = "";
                                        }
                                    }
                                });
                            } else {
                                tts = null; // the engine went away; a later call may try again
                            }
                        }
                    }
                });
            } catch (Exception e) {
                tts = null;
            }
        }
    }

    /**
     * Reads the words aloud in the voice the user picked. A voice must never
     * throw or block: without an engine, or with nothing to say, it is still.
     */
    static void speak(Context c, String text) {
        if (Config.voice(c).equals("off") || !speakable(text)) return;
        ensure(c);
        try {
            synchronized (LOCK) {
                if (tts == null || !ready) return;
                String name = Config.voice(c);
                tts.setLanguage(Locale.forLanguageTag(languageOf(name)));
                applyVoice(name);
                tts.setSpeechRate(Config.ttsRate(c));
                String id = "u" + System.nanoTime();
                if (tts.speak(clean(text), TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS) {
                    speaking = id;
                }
            }
        } catch (Exception e) {
            speaking = "";
        }
    }

    /** Stops whatever is speaking. */
    static void stop() {
        try {
            synchronized (LOCK) {
                if (tts != null && ready) tts.stop();
            }
        } catch (Exception e) {
            // the engine is already gone
        }
        speaking = "";
    }

    /** Whether a word is being read right now. */
    static boolean speaking() {
        return !speaking.isEmpty();
    }

    /**
     * Puts the engine on the voice for the name: the first of the name's
     * language, or the second. The ask is made the way this build of the
     * platform allows it — the newer word first, the older one behind it —
     * and when neither is there, the engine keeps the language's own voice.
     */
    private static void applyVoice(String name) {
        try {
            Set<Voice> all = tts.getVoices();
            if (all == null || all.isEmpty()) return;
            List<Voice> fit = new ArrayList<>();
            String lang = languageOf(name);
            for (Voice v : all) {
                if (v == null || v.getLocale() == null) continue;
                if (lang.startsWith(v.getLocale().getLanguage())) fit.add(v);
            }
            if (fit.isEmpty()) fit = new ArrayList<>(all);
            int slot = "swara".equals(name) || "arav".equals(name) ? 0 : 1;
            Voice voice = fit.size() > slot ? fit.get(slot) : fit.get(0);
            for (String word : new String[]{"selectVoice", "setVoice"}) {
                try {
                    tts.getClass().getMethod(word, Voice.class).invoke(tts, voice);
                    return;
                } catch (NoSuchMethodException e) {
                    // this platform does not have that word; the next one may
                }
            }
        } catch (Exception e) {
            // the engine keeps its own voice for the language
        }
    }

    /** Whether the words are worth reading at all. */
    private static boolean speakable(String text) {
        if (text == null) return false;
        int letters = 0;
        for (int i = 0; i < text.length() && letters < 5; i++) {
            if (Character.isLetterOrDigit(text.charAt(i))) letters++;
        }
        return letters > 0;
    }

    /** The words, without the signs of a written page: links as their words, no marks. */
    static String clean(String text) {
        String t = text
                .replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1")
                .replaceAll("`+", " ")
                .replaceAll("(?m)^\\s{0,3}#{1,6}\\s+", " ")
                .replaceAll("(?m)^\\s*[-*+]\\s+", " ")
                .replaceAll("[*_|>#]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (t.length() > 900) t = t.substring(0, 900).trim() + " …";
        return t;
    }

    /**
     * Whether the words pick the phone's voice — "muze arav ki awaaz do", "use the
     * emma voice", "awaaz band karo" — and which one they pick. Null when the
     * words are not about the voice.
     */
    static String voiceCommand(String text) {
        if (text == null) return null;
        String t = text.toLowerCase().trim();
        if (t.length() > 140) return null;
        for (String name : NAMES) {
            if (picks(t, name)) return name;
        }
        boolean voiceWord = t.contains("awaaz") || t.contains("aawaz") || t.contains("voice");
        if (voiceWord && (t.contains("band") || t.contains("off") || t.contains("mat sunao")
                || t.contains("stop") || t.contains("mat padh"))) return "off";
        return null;
    }

    /** The name stands alone, and the words of a voice are near it. */
    private static boolean picks(String t, String name) {
        int at = t.indexOf(name);
        while (at >= 0) {
            int end = at + name.length();
            boolean whole = (at == 0 || !Character.isLetterOrDigit(t.charAt(at - 1)))
                    && (end >= t.length() || !Character.isLetterOrDigit(t.charAt(end)));
            if (whole) {
                int from = Math.max(0, at - 36);
                int to = Math.min(t.length(), end + 36);
                String around = t.substring(from, to);
                if (around.contains("awaaz") || around.contains("aawaz") || around.contains("voice")
                        || around.contains("bula") || around.contains("bulwa")) return true;
            }
            at = t.indexOf(name, end);
        }
        return false;
    }

    /** The name as the phone shows and says it. */
    static String shown(String name) {
        switch (name) {
            case "emma":
                return "Emma";
            case "swara":
                return "Swara";
            case "anaya":
                return "Anaya";
            case "arav":
                return "Arav";
            case "rohan":
                return "Rohan";
            default:
                return "";
        }
    }
}
