package com.termant.app;

import android.content.Context;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.Uri;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * The app's speaking voice: the line's own Gemini voice. The words go to the
 * server in Ubuntu, the audio comes back, and the phone plays it — at the
 * speed the user set, and a tap (or a word of the user's own) cuts it off.
 * A voice must never throw or block: when the line is asleep or far away,
 * it says so in the log and stays quiet.
 */
final class Speak {

    /** The party that wants to know when the voice begins to speak and when it stops. */
    static interface Chime {
        void voiceChanged(boolean speaking);
    }

    private static final Object LOCK = new Object();
    private static Context host;
    private static MediaPlayer player;
    private static File playing;
    private static boolean speakingNow;
    private static volatile Chime chime;
    private static volatile int generation;

    private Speak() {
    }

    static void setChime(Chime c) {
        chime = c;
    }

    private static void ring(boolean speaking) {
        Chime c = chime;
        if (c != null) c.voiceChanged(speaking);
    }

    /** Refresh the visible voice indicator when the streaming phone engine changes. */
    static void streamChanged() { ring(speaking()); }

    /**
     * Reads the words in the line's voice. The line may take a breath to
     * wake and answer; the asking goes on its own hand, and the screen
     * never waits with it.
     */
    static void speak(Context c, String text) {
        if (!speakable(text)) return;
        host = c.getApplicationContext();
        stop();
        final int gen = generation;
        final String[] parts = sentences(clean(text));
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!Gvoice.of(host).ensureRunning()) {
                        Log.i("Termant", "speak: the line did not answer");
                        return;
                    }
                    // Fast path: fetch the first sentence and start speaking it
                    // while the next one is already downloading, so a long
                    // answer is heard almost at once instead of after the
                    // whole audio has arrived.
                    File next = download(parts[0]);
                    for (int i = 0; i < parts.length; i++) {
                        File f = next;
                        next = null;
                        if (f == null) {
                            Log.i("Termant", "speak: the line gave no audio");
                            return;
                        }
                        if (i + 1 < parts.length) {
                            final String upcoming = parts[i + 1];
                            final File[] box = new File[1];
                            Thread fetch = new Thread(new Runnable() {
                                @Override
                                public void run() {
                                    try {
                                        box[0] = download(upcoming);
                                    } catch (Exception e) {
                                        box[0] = null;
                                    }
                                }
                            }, "termant-speak-fetch");
                            fetch.start();
                            playAndWait(f, gen);
                            fetch.join();
                            next = box[0];
                        } else {
                            playAndWait(f, gen);
                        }
                        if (gen != generation) { delete(next); return; } // stopped by the user
                    }
                } catch (Exception e) {
                    Log.i("Termant", "speak: " + e);
                }
            }
        }, "termant-speak").start();
    }

    /** The words split into sentences, so speech can start on the first one. */
    private static String[] sentences(String text) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            cur.append(ch);
            boolean end = ch == '.' || ch == '!' || ch == '?' || ch == '।' || ch == '\n';
            if (end && cur.length() >= 12) {
                out.add(cur.toString().trim());
                cur.setLength(0);
            } else if (cur.length() >= 220) {
                out.add(cur.toString().trim());
                cur.setLength(0);
            }
        }
        if (cur.toString().trim().length() > 0) out.add(cur.toString().trim());
        if (out.isEmpty()) out.add(text);
        return out.toArray(new String[0]);
    }

    /** Plays one piece and waits for it to finish (or be stopped). */
    private static void playAndWait(File f, int ticket) throws Exception {
        play(f, ticket);
        MediaPlayer mp;
        synchronized (LOCK) {
            mp = playing == f ? player : null;
        }
        if (mp == null) {
            delete(f);
            return;
        }
        while (true) {
            synchronized (LOCK) {
                if (player != mp) return; // finished, or a newer voice took over
            }
            Thread.sleep(80);
        }
    }

    /** Stops whatever is speaking. A word of the user's own is a stop too. */
    static void stop() {
        TermService service = TermService.get();
        if (service != null) service.cancelStreamingVoice();
        else StreamingReplyVoice.stop();
        ReplySpeech.stop();
        File gone;
        boolean was;
        synchronized (LOCK) {
            ++generation;
            was = speakingNow;
            if (player != null) {
                try {
                    player.stop();
                    player.release();
                } catch (Exception e) {
                    // the voice is already gone
                }
                player = null;
            }
            gone = playing;
            playing = null;
            speakingNow = false;
        }
        delete(gone);
        if (was) ring(false);
    }

    /** Whether a word is being read right now. */
    static boolean speaking() {
        if (ReplySpeech.active() || StreamingReplyVoice.active()) return true;
        synchronized (LOCK) {
            return speakingNow;
        }
    }

    /** The speed, live: a change while the voice is speaking is heard right away. */
    static void setRate(float rate) {
        synchronized (LOCK) {
            if (player != null) {
                try {
                    player.setPlaybackParams(new PlaybackParams().setSpeed(rate));
                } catch (Exception e) {
                    // the voice keeps its own pace until the next word
                }
            }
        }
    }

    /** The line's audio for the words, as a file the phone can play. Null when it cannot. */
    private static File download(String text) throws Exception {
        HttpURLConnection c = null;
        try {
            URL u = new URL(Gvoice.BASE + "/tts");
            c = (HttpURLConnection) u.openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(8000);
            c.setReadTimeout(60000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            c.getOutputStream().write(
                    ("text=" + java.net.URLEncoder.encode(text, "UTF-8")).getBytes("UTF-8"));
            if (c.getResponseCode() != 200) return null;
            File f = new File(host.getCacheDir(), "speak-" + System.nanoTime() + ".wav");
            InputStream in = c.getInputStream();
            OutputStream out = new FileOutputStream(f);
            try {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } finally {
                try {
                    out.close();
                } catch (Exception e) {
                    // it is closed enough
                }
                in.close();
            }
            return f.length() > 0 ? f : null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /**
     * The file, played at the speed the user set. A player made on a worker
     * thread cannot be trusted to call back when it is done — a watcher waits
     * for the end, and only it puts the voice to rest.
     */
    private static void play(final File f, int ticket) {
        final MediaPlayer mp;
        synchronized (LOCK) {
            if (ticket != generation || player != null) { delete(f); return; } // a newer voice took over
            try {
                mp = new MediaPlayer();
                mp.setDataSource(host, Uri.fromFile(f));
                mp.setPlaybackParams(new PlaybackParams().setSpeed(Config.ttsRate(host)));
                mp.prepare();
            } catch (Exception e) {
                Log.i("Termant", "speak: the audio would not play: " + e);
                delete(f);
                return;
            }
            player = mp;
            playing = f;
            speakingNow = true;
        }
        mp.start();
        ring(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    while (mp.isPlaying()) Thread.sleep(50);
                } catch (Exception e) {
                    // the audio is already over
                }
                boolean mine;
                synchronized (LOCK) {
                    mine = player == mp;
                    if (mine) {
                        player = null;
                        playing = null;
                        speakingNow = false;
                    }
                }
                if (mine) {
                    delete(f);
                    ring(false);
                }
            }
        }, "termant-speak-wait").start();
    }

    private static void delete(File f) {
        if (f == null) return;
        try {
            f.delete();
        } catch (Exception e) {
            // the file will go with the cache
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
}
