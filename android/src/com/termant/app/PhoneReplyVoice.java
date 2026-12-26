package com.termant.app;

import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Synthesizes a temporary WAV using the phone's TTS engine, never phone say. */
final class PhoneReplyVoice {
    interface Guard { boolean current(); }
    private PhoneReplyVoice() { }

    /** Worker thread only. Android TTS engines may use a network themselves. */
    static File synthesize(Context context, String text, String persona, Guard guard) throws Exception {
        final CountDownLatch ready = new CountDownLatch(1);
        final AtomicInteger init = new AtomicInteger(TextToSpeech.ERROR);
        TextToSpeech tts = null;
        File file = null;
        boolean success = false;
        try {
            tts = new TextToSpeech(context, new TextToSpeech.OnInitListener() {
                @Override public void onInit(int status) { init.set(status); ready.countDown(); }
            });
            if (!await(ready, guard, 15000) || init.get() != TextToSpeech.SUCCESS)
                throw new IOException("phone voice unavailable");
            if (!guard.current()) throw new InterruptedException();
            android.util.Log.i("Termant", "phone reply voice: engine ready");
            boolean hindiText = text.matches("(?s).*[\\u0900-\\u097f].*");
            Locale preferred = hindiText || "hi".equals(Lang.current(context))
                    ? new Locale("hi", "IN") : new Locale("en", "IN");
            int language = tts.setLanguage(preferred);
            if (language == TextToSpeech.LANG_MISSING_DATA || language == TextToSpeech.LANG_NOT_SUPPORTED) {
                if (hindiText) throw new IOException("Hindi phone voice unavailable");
                preferred = Locale.ENGLISH;
                language = tts.setLanguage(preferred);
                if (language == TextToSpeech.LANG_MISSING_DATA || language == TextToSpeech.LANG_NOT_SUPPORTED)
                    throw new IOException("phone language unavailable");
            }
            android.util.Log.i("Termant", "phone reply voice: language ready");
            Voice voice = null;
            try { voice = best(tts.getVoices(), preferred, persona); } catch (RuntimeException ignored) { }
            if (voice != null) tts.setVoice(voice);
            tts.setPitch(PersonaVoice.pitch(persona));
            tts.setSpeechRate(PersonaVoice.speed(persona));
            file = File.createTempFile("reply-phone-", ".wav", context.getCacheDir());
            final CountDownLatch complete = new CountDownLatch(1);
            final AtomicInteger outcome = new AtomicInteger(TextToSpeech.ERROR);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { outcome.set(TextToSpeech.SUCCESS); complete.countDown(); }
                @Override public void onError(String id) { complete.countDown(); }
                @Override public void onError(String id, int code) { complete.countDown(); }
            });
            int limit = Math.max(1, TextToSpeech.getMaxSpeechInputLength() - 1);
            String spoken = text.length() <= limit ? text : text.substring(0, limit);
            int queued = tts.synthesizeToFile(spoken, new Bundle(), file, "termant-reply");
            android.util.Log.i("Termant", "phone reply voice: synthesis queued " + (queued == TextToSpeech.SUCCESS));
            if (queued != TextToSpeech.SUCCESS || !await(complete, guard, 45000)
                    || outcome.get() != TextToSpeech.SUCCESS || file.length() <= 44)
                throw new IOException("phone voice did not synthesize");
            if (!guard.current()) throw new InterruptedException();
            success = true;
            return file;
        } finally {
            if (tts != null) {
                try { tts.stop(); } catch (Exception ignored) { }
                try { tts.shutdown(); } catch (Exception ignored) { }
            }
            if (!success && file != null) file.delete();
        }
    }

    private static boolean await(CountDownLatch latch, Guard guard, long timeout) throws InterruptedException {
        long until = android.os.SystemClock.elapsedRealtime() + timeout;
        while (guard.current() && android.os.SystemClock.elapsedRealtime() < until) {
            if (latch.await(200, TimeUnit.MILLISECONDS)) return true;
        }
        return false;
    }

    private static Voice best(Set<Voice> voices, Locale locale, String persona) {
        if (voices == null) return null;
        Voice chosen = null;
        int high = Integer.MIN_VALUE;
        for (Voice voice : voices) {
            if (voice == null || voice.getLocale() == null || !locale.getLanguage().equals(voice.getLocale().getLanguage())) continue;
            Set<String> features = voice.getFeatures();
            if (features != null && features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
            int score = PersonaVoice.labelledGenderScore(voice.getName(), persona);
            if (!voice.isNetworkConnectionRequired()) score += 20;
            if (locale.getCountry().equalsIgnoreCase(voice.getLocale().getCountry())) score += 4;
            if (chosen == null || score > high || (score == high && voice.getName().compareTo(chosen.getName()) < 0)) {
                high = score; chosen = voice;
            }
        }
        return chosen;
    }
}
