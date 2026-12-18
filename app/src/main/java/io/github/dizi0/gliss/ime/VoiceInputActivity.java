package io.github.dizi0.gliss.ime;

import io.github.dizi0.gliss.R;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.widget.Toast;
import java.util.ArrayList;

/**
 * Microphone button when Google voice typing is not enabled as a keyboard: opens Google's dictation
 * dialog (RecognizerIntent) over the app, then hands the text to the keyboard, which types it when
 * the field gets the focus back ({@link GlissImeService#takePendingVoiceText()}).
 */
public final class VoiceInputActivity extends Activity {

    public static final String EXTRA_LANGUAGE_TAG = "lang";
    private static final int REQUEST = 1;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(io.github.dizi0.gliss.prefs.AppLocale.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            return;  // recreated while the dialog is open: its result still comes here
        }
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        String lang = getIntent().getStringExtra(EXTRA_LANGUAGE_TAG);
        if (lang != null) {
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        }
        try {
            launchRecognizer(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, getString(R.string.voice_unavailable), Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @SuppressWarnings("deprecation")
    private void launchRecognizer(Intent intent) {
        startActivityForResult(intent, REQUEST);
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST && resultCode == RESULT_OK && data != null) {
            ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (results != null && !results.isEmpty() && !results.get(0).trim().isEmpty()) {
                GlissImeService.setPendingVoiceText(results.get(0).trim());
            }
        }
        finish();
        disableCloseTransition();
    }

    @SuppressWarnings("deprecation")
    private void disableCloseTransition() {
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0);
        } else {
            overridePendingTransition(0, 0);
        }
    }
}
