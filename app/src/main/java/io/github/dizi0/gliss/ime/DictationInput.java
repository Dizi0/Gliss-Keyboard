package io.github.dizi0.gliss.ime;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.speech.SpeechRecognizer;
import android.view.inputmethod.InputConnection;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;

/** Dictation (microphone button): the words appear in the field as they are spoken. */
final class DictationInput {

    private final TypingController typing;
    private final TypingController.Host host;
    private final GlissKeyboardView keyboard;
    private final CandidatesBarView bar;
    private final KeyboardPreferences prefs;

    private VoiceDictation dictation;
    private boolean dictLead;      // current sentence: space before it...
    private boolean dictCap;       // ...and capital letter
    private boolean dictStarted;   // current sentence has text in the field (composing)
    private String dictLang = "fr-FR";

    DictationInput(TypingController typing, TypingController.Host host, GlissKeyboardView keyboard,
                   CandidatesBarView bar, KeyboardPreferences prefs) {
        this.typing = typing;
        this.host = host;
        this.keyboard = keyboard;
        this.bar = bar;
        this.prefs = prefs;
    }

    boolean isActive() {
        return dictation != null && dictation.isActive();
    }

    /** Microphone button: starts dictation, or stops it. */
    void toggle() {
        if (dictation != null && dictation.isActive()) {
            stop();
            return;
        }
        Context ctx = keyboard.getContext();
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            host.onMicPermissionNeeded();
            return;
        }
        if (!VoiceDictation.isAvailable(ctx)) {
            host.onDictationUnavailable();
            return;
        }
        typing.reset();
        if (dictation == null) {
            dictation = new VoiceDictation(ctx, new VoiceDictation.Callback() {
                @Override
                public void onPartial(String text) {
                    showDictated(text, false);
                }

                @Override
                public void onFinal(String text) {
                    showDictated(text, true);
                }

                @Override
                public void onListening(boolean listening) {
                    if (bar != null) {
                        bar.setMicActive(listening);
                        bar.setLivePreviewText(listening ? keyboard.getContext().getString(R.string.dict_listening) : null);
                    }
                }

                @Override
                public void onFailure(int error) {
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        if (bar != null) bar.flashMessage(keyboard.getContext().getString(R.string.dict_mic_denied));
                        host.onMicPermissionNeeded();
                        return;
                    }
                    if (bar == null) return;
                    String msg = switch (error) {
                        case SpeechRecognizer.ERROR_NETWORK,
                             SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> keyboard.getContext().getString(R.string.dict_no_network);
                        case SpeechRecognizer.ERROR_AUDIO -> keyboard.getContext().getString(R.string.dict_no_audio);
                        case SpeechRecognizer.ERROR_NO_MATCH,
                             SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> keyboard.getContext().getString(R.string.dict_no_speech);
                        case SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> keyboard.getContext().getString(R.string.dict_busy);
                        default -> keyboard.getContext().getString(R.string.dict_unavailable);
                    };
                    bar.flashMessage(msg);
                }
            });
        }
        dictStarted = false;
        dictLang = prefs.speechTag();
        dictation.start(dictLang);
    }

    void stop() {
        if (dictation != null && dictation.isActive()) {
            dictation.stop();
        }
    }

    /** Keyboard closed for good: release the recognizer. */
    void release() {
        if (dictation != null) {
            dictation.destroy();
            dictation = null;
        }
        if (bar != null) bar.setMicActive(false);
    }

    private void showDictated(String text, boolean done) {
        InputConnection ic = host.inputConnection();
        if (ic == null) return;
        typing.beginEdit();
        try {
            if (text == null || text.isEmpty()) {
                if (dictStarted) {
                    ic.setComposingText("", 1);
                    ic.finishComposingText();
                }
                dictStarted = false;
                return;
            }
            if (!dictStarted) {
                CharSequence before = ic.getTextBeforeCursor(48, 0);
                dictLead = SwipeCommitHelper.needsLeadingSpace(before, true);
                dictCap = SwipeCommitHelper.shouldAutoCapitalize(before, prefs.isAutoCap());
                dictStarted = true;
            }
            String t = SpokenPunctuation.apply(text.trim(), dictLang, done);
            if (t.isEmpty()) return;
            if (prefs.isArabicTashkeel() && keyboard.getContext() != null) {
                CharSequence prevBefore = ic.getTextBeforeCursor(48, 0);
                t = ArabicTashkeel.get(keyboard.getContext())
                        .diacritizeSentence(SwipeCommitHelper.contextWord(prevBefore), t);
            }
            if (dictCap) t = Character.toUpperCase(t.charAt(0)) + t.substring(1);
            if (dictLead && !SpokenPunctuation.startsWithSign(t)) t = " " + t;
            if (done) {
                ic.commitText(t, 1);
                dictStarted = false;
            } else {
                ic.setComposingText(t, 1);
            }
        } finally {
            typing.endEdit();
        }
    }
}
