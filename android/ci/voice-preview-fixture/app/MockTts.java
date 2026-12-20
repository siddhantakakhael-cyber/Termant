package com.whatsapp;

import android.media.AudioFormat;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;

/** TEST ONLY: synthetic tone, not a human or a Gemini voice. */
public final class MockTts extends TextToSpeechService {
    @Override protected String[] onGetLanguage() { return new String[]{"eng", "IND", ""}; }
    @Override protected int onIsLanguageAvailable(String language, String country, String variant) {
        return "eng".equals(language) || "hin".equals(language)
                ? TextToSpeech.LANG_COUNTRY_AVAILABLE : TextToSpeech.LANG_NOT_SUPPORTED;
    }
    @Override protected int onLoadLanguage(String language, String country, String variant) {
        return onIsLanguageAvailable(language, country, variant);
    }
    @Override protected void onStop() { }
    @Override protected void onSynthesizeText(SynthesisRequest request, SynthesisCallback callback) {
        if (request.getCharSequenceText().toString().contains("fixture error")) { callback.error(); callback.done(); return; }
        callback.start(16000, AudioFormat.ENCODING_PCM_16BIT, 1);
        byte[] tone = new byte[3200];
        for (int i = 0; i < tone.length / 2; i++) {
            short sample = (short) (1200 * Math.sin(i * 2 * Math.PI * 440 / 16000));
            tone[2*i] = (byte) sample; tone[2*i+1] = (byte) (sample >> 8);
        }
        for (int i = 0; i < 20; i++) if (callback.audioAvailable(tone, 0, tone.length) != TextToSpeech.SUCCESS) return;
        callback.done();
    }
}
