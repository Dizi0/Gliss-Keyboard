package io.github.dizi0.gliss.settings;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.widget.Toast;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.GestureLog;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.ProfileBackup;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Files the user picks or creates from the settings: background image, profile backup, gesture log. */
final class SettingsFiles {

    private static final int REQ_PICK_BACKGROUND = 43;
    private static final int REQ_EXPORT_LOG = 44;
    private static final int REQ_EXPORT_PROFILE = 45;
    private static final int REQ_IMPORT_PROFILE = 46;

    private final SettingsActivity activity;

    SettingsFiles(SettingsActivity activity) {
        this.activity = activity;
    }

    void pickBackground() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        start(intent, REQ_PICK_BACKGROUND, R.string.look_no_gallery);
    }

    void importProfile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        start(intent, REQ_IMPORT_PROFILE, R.string.no_file_manager);
    }

    void exportProfile() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        intent.putExtra(Intent.EXTRA_TITLE, "gliss_profil_" + today() + ".zip");
        start(intent, REQ_EXPORT_PROFILE, R.string.no_file_manager);
    }

    void exportGestureLog() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/tab-separated-values");
        intent.putExtra(Intent.EXTRA_TITLE, "gliss_gestes_" + today() + ".tsv");
        start(intent, REQ_EXPORT_LOG, R.string.no_file_manager);
    }

    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
    }

    private void start(Intent intent, int request, int errorText) {
        try {
            activity.startActivityForResult(intent, request);
        } catch (ActivityNotFoundException e) {
            toast(errorText);
        }
    }

    void onResult(int request, int result, Intent data) {
        Uri uri = result == Activity.RESULT_OK && data != null ? data.getData() : null;
        if (uri == null) return;
        switch (request) {
            case REQ_PICK_BACKGROUND -> onBackgroundPicked(uri);
            case REQ_IMPORT_PROFILE -> readProfile(uri);
            case REQ_EXPORT_PROFILE -> export(uri, out -> ProfileBackup.exportTo(activity, out), R.string.profile_exported);
            case REQ_EXPORT_LOG -> export(uri, out -> GestureLog.get(activity).exportTo(out), R.string.log_exported);
            default -> { }
        }
    }

    private interface Writer {
        void write(OutputStream out) throws Exception;
    }

    private void export(Uri uri, Writer writer, int doneText) {
        activity.runInBackground(() -> {
            int msg;
            try (OutputStream out = activity.getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("no stream");
                writer.write(out);
                msg = doneText;
            } catch (Exception e) {
                msg = R.string.export_failed;
            }
            final int m = msg;
            activity.runOnUiIfAlive(() -> toast(m));
        });
    }

    private void readProfile(Uri uri) {
        activity.runInBackground(() -> {
            boolean ok = false;
            try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("no stream");
                ProfileBackup.importFrom(activity, in);
                ok = true;
            } catch (Exception ignored) {
                // Told below.
            }
            final boolean imported = ok;
            activity.runOnUiIfAlive(() -> {
                toast(imported ? R.string.profile_restored : R.string.profile_invalid);
                if (imported) activity.recreate();
            });
        });
    }

    private void toast(int text) {
        Toast.makeText(activity, activity.getString(text), Toast.LENGTH_SHORT).show();
    }

    /** Copies the chosen picture into the app (at most 1600 px wide) so the keyboard can read it. */
    private void onBackgroundPicked(Uri uri) {
        Toast.makeText(activity, activity.getString(R.string.look_adding_image), Toast.LENGTH_SHORT).show();
        activity.runInBackground(() -> {
            boolean ok = false;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                    BitmapFactory.decodeStream(in, null, o);
                }
                int sample = 1;
                while (Math.max(o.outWidth, o.outHeight) / sample > 1600) sample *= 2;
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = sample;
                Bitmap bmp;
                try (InputStream in = activity.getContentResolver().openInputStream(uri)) {
                    bmp = BitmapFactory.decodeStream(in, null, o2);
                }
                if (bmp != null) {
                    try {
                        File f = new File(activity.getFilesDir(), KeyboardPreferences.BACKGROUND_FILE);
                        try (FileOutputStream out = new FileOutputStream(f)) {
                            ok = bmp.compress(Bitmap.CompressFormat.JPEG, 88, out);
                        }
                    } finally {
                        bmp.recycle();
                    }
                }
            } catch (Exception | OutOfMemoryError e) {
                ok = false;
            }
            final boolean done = ok;
            activity.runOnUiIfAlive(() -> {
                if (done) {
                    int seq = (int) (System.currentTimeMillis() / 1000L) & 0x7FFFFFFF;
                    activity.prefs().setBackgroundImageSeq(seq == 0 ? 1 : seq);
                    activity.refreshLivePreviewAppearance();
                } else {
                    Toast.makeText(activity, activity.getString(R.string.look_bad_image), Toast.LENGTH_SHORT).show();
                }
            });
        });
    }
}
