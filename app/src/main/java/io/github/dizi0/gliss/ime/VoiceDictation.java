package io.github.dizi0.gliss.ime;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import java.util.ArrayList;

/**
 * Dictation inside the keyboard: Google's speech recognition service (the one behind "Saisie vocale
 * Google"), with the words shown as they are recognised. Keeps listening sentence after sentence
 * until stopped, or until the user stays silent.
 */
final class VoiceDictation implements RecognitionListener {

    interface Callback {
        /** Words recognised so far in the current sentence (replaces the previous partial). */
        void onPartial(String text);

        /** The sentence is final. */
        void onFinal(String text);

        void onListening(boolean listening);

        /** Could not listen: permission missing, no recognition service, network... */
        void onFailure(int error);
    }

    private final Context context;
    private final Callback callback;
    private SpeechRecognizer recognizer;
    private boolean active;
    private String language = "fr-FR";
    private boolean heardSomething;

    VoiceDictation(Context context, Callback callback) {
        this.context = context;
        this.callback = callback;
    }

    static boolean isAvailable(Context context) {
        return SpeechRecognizer.isRecognitionAvailable(context);
    }

    boolean isActive() {
        return active;
    }

    void start(String languageTag) {
        language = languageTag;
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context);
            recognizer.setRecognitionListener(this);
        }
        active = true;
        callback.onListening(true);
        listen();
    }

    private void listen() {
        heardSomething = false;
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, language);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.getPackageName());
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            // Punctuation and capitals from the recognizer itself (Android 13+).
            intent.putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY);
        }
        recognizer.startListening(intent);
    }

    /** Stops listening; what was already said is finalised (onFinal may still come). */
    void stop() {
        if (!active) return;
        active = false;
        if (recognizer != null) {
            recognizer.stopListening();
        }
        callback.onListening(false);
    }

    void destroy() {
        active = false;
        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }
    }

    private static String first(Bundle results) {
        ArrayList<String> list = results != null
                ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
        return list != null && !list.isEmpty() ? list.get(0) : null;
    }

    @Override
    public void onPartialResults(Bundle partialResults) {
        String text = first(partialResults);
        if (text != null && !text.isEmpty()) {
            heardSomething = true;
            callback.onPartial(text);
        }
    }

    @Override
    public void onResults(Bundle results) {
        String text = first(results);
        if (text != null && !text.trim().isEmpty()) {
            callback.onFinal(text.trim());
        } else {
            callback.onPartial("");
        }
        if (active) {
            listen();  // next sentence
        }
    }

    @Override
    public void onError(int error) {
        callback.onPartial("");
        boolean silence = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
        if (active && silence && heardSomething) {
            listen();  // a pause between two sentences
            return;
        }
        boolean wasActive = active;
        active = false;
        callback.onListening(false);
        if (wasActive && !silence && error != SpeechRecognizer.ERROR_CLIENT) {
            callback.onFailure(error);
        }
    }

    @Override public void onReadyForSpeech(Bundle params) { }
    @Override public void onBeginningOfSpeech() { }
    @Override public void onRmsChanged(float rmsdB) { }
    @Override public void onBufferReceived(byte[] buffer) { }
    @Override public void onEndOfSpeech() { }
    @Override public void onEvent(int eventType, Bundle params) { }
}
