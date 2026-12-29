package io.github.dizi0.gliss.prefs;

import android.content.Context;
import android.content.SharedPreferences;
import io.github.dizi0.gliss.engine.NativeSwipeEngine;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Exports and restores a complete user profile (preferences, personal dictionary, learned word
 * history, and trace memory) as a single ZIP archive.
 */
public final class ProfileBackup {

    private static final String ENTRY_PREFS = "prefs.json";
    private static final String ENTRY_SHORTCUTS = "shortcuts.json";
    private static final String ENTRY_USER_DICT = "user_dict.json";
    private static final String[] DATA_FILES = {"user_history.tsv", "trace_memory.tsv"};
    private static final int MAX_JSON_ENTRY_BYTES = 2 * 1024 * 1024;

    private ProfileBackup() {
    }

    public static void exportTo(Context context, OutputStream out) throws IOException {
        Context app = context.getApplicationContext();
        SharedPreferences sp = new KeyboardPreferences(app).raw();
        JSONObject root = new JSONObject();
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            try {
                Object v = e.getValue();
                JSONObject item = new JSONObject();
                if (v instanceof Boolean) {
                    item.put("t", "b").put("v", v);
                } else if (v instanceof Integer) {
                    item.put("t", "i").put("v", v);
                } else if (v instanceof Long) {
                    item.put("t", "l").put("v", v);
                } else if (v instanceof Float) {
                    item.put("t", "f").put("v", ((Float) v).doubleValue());
                } else if (v instanceof String) {
                    item.put("t", "s").put("v", v);
                } else if (v instanceof Set<?>) {
                    JSONArray arr = new JSONArray();
                    for (Object s : (Set<?>) v) {
                        if (s != null) arr.put(s.toString());
                    }
                    item.put("t", "set").put("v", arr);
                } else {
                    continue;
                }
                root.put(e.getKey(), item);
            } catch (JSONException ignored) {
                // Skip unserializable entry.
            }
        }

        File dir = app.getFilesDir();
        String shortcutsJson = app.getSharedPreferences("gliss_text_shortcuts", Context.MODE_PRIVATE)
                .getString("shortcuts", "[]");
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry(ENTRY_PREFS));
            zos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry(ENTRY_SHORTCUTS));
            zos.write((shortcutsJson != null ? shortcutsJson : "[]").getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry(ENTRY_USER_DICT));
            zos.write(exportUserDictJson(app).getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();

            byte[] buf = new byte[16 * 1024];
            for (String name : DATA_FILES) {
                File f = new File(dir, name);
                if (!f.isFile()) continue;
                zos.putNextEntry(new ZipEntry(name));
                try (FileInputStream fis = new FileInputStream(f)) {
                    int n;
                    while ((n = fis.read(buf)) > 0) zos.write(buf, 0, n);
                }
                zos.closeEntry();
            }
        }
    }

    public static void importFrom(Context context, InputStream in) throws IOException {
        Context app = context.getApplicationContext();
        File dir = app.getFilesDir();
        boolean sawPrefs = false;
        try (ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (ENTRY_PREFS.equals(name)) {
                    byte[] bytes = readEntryBytes(zis);
                    restorePrefs(app, new String(bytes, StandardCharsets.UTF_8));
                    sawPrefs = true;
                } else if (ENTRY_SHORTCUTS.equals(name)) {
                    byte[] bytes = readEntryBytes(zis);
                    app.getSharedPreferences("gliss_text_shortcuts", Context.MODE_PRIVATE)
                            .edit()
                            .putString("shortcuts", new String(bytes, StandardCharsets.UTF_8))
                            .commit();
                } else if (ENTRY_USER_DICT.equals(name)) {
                    byte[] bytes = readEntryBytes(zis);
                    restoreUserDictJson(app, new String(bytes, StandardCharsets.UTF_8));
                } else {
                    for (String allowed : DATA_FILES) {
                        if (allowed.equals(name)) {
                            File target = new File(dir, allowed);
                            File tmp = new File(dir, allowed + ".tmp");
                            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                                byte[] buf = new byte[16 * 1024];
                                int n;
                                while ((n = zis.read(buf)) > 0) fos.write(buf, 0, n);
                            }
                            if (!tmp.renameTo(target)) {
                                copyFile(tmp, target);
                                //noinspection ResultOfMethodCallIgnored
                                tmp.delete();
                            }
                            break;
                        }
                    }
                }
                zis.closeEntry();
            }
        }
        if (!sawPrefs) {
            throw new IOException("Invalid Gliss profile archive");
        }
        UserHistory.get(app).reload();
        NativeSwipeEngine.reloadLearnedData();
        TextShortcutsStore.get(app).reload();
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (FileInputStream fis = new FileInputStream(src);
             FileOutputStream fos = new FileOutputStream(dst, false)) {
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = fis.read(buf)) > 0) {
                fos.write(buf, 0, n);
            }
        }
    }

    private static void restorePrefs(Context app, String json) throws IOException {
        try {
            JSONObject root = new JSONObject(json);
            KeyboardPreferences kp = new KeyboardPreferences(app);
            int nextSeq = kp.getChangeSeq() + 1;
            SharedPreferences.Editor ed = kp.raw().edit().clear();
            JSONArray keys = root.names();
            if (keys != null) {
                for (int i = 0; i < keys.length(); i++) {
                    String k = keys.getString(i);
                    JSONObject item = root.getJSONObject(k);
                    String t = item.optString("t");
                    switch (t) {
                        case "b" -> ed.putBoolean(k, item.getBoolean("v"));
                        case "i" -> ed.putInt(k, item.getInt("v"));
                        case "l" -> ed.putLong(k, item.getLong("v"));
                        case "f" -> ed.putFloat(k, (float) item.getDouble("v"));
                        case "s" -> ed.putString(k, item.getString("v"));
                        case "set" -> {
                            JSONArray arr = item.getJSONArray("v");
                            Set<String> set = new HashSet<>(arr.length());
                            for (int j = 0; j < arr.length(); j++) set.add(arr.getString(j));
                            ed.putStringSet(k, set);
                        }
                        default -> {}
                    }
                }
            }
            ed.putInt("prefs_change_seq", nextSeq);
            ed.commit();
        } catch (JSONException e) {
            throw new IOException("Corrupted profile JSON", e);
        }
    }

    private static String exportUserDictJson(Context app) {
        SharedPreferences dict = app.getSharedPreferences("gliss_user_dict", Context.MODE_PRIVATE);
        JSONObject obj = new JSONObject();
        try {
            JSONArray words = new JSONArray();
            Set<String> wSet = dict.getStringSet("custom_words", null);
            if (wSet != null) {
                for (String w : wSet) words.put(w);
            }
            JSONArray blocked = new JSONArray();
            Set<String> bSet = dict.getStringSet("blocked_words", null);
            if (bSet != null) {
                for (String b : bSet) blocked.put(b);
            }
            obj.put("custom_words", words);
            obj.put("blocked_words", blocked);
        } catch (JSONException ignored) {
        }
        return obj.toString();
    }

    private static void restoreUserDictJson(Context app, String json) throws IOException {
        try {
            JSONObject obj = new JSONObject(json);
            Set<String> words = new HashSet<>();
            JSONArray wArr = obj.optJSONArray("custom_words");
            if (wArr != null) {
                for (int i = 0; i < wArr.length(); i++) {
                    String w = wArr.optString(i, "").trim();
                    if (!w.isEmpty()) words.add(w);
                }
            }
            Set<String> blocked = new HashSet<>();
            JSONArray bArr = obj.optJSONArray("blocked_words");
            if (bArr != null) {
                for (int i = 0; i < bArr.length(); i++) {
                    String b = bArr.optString(i, "").trim();
                    if (!b.isEmpty()) blocked.add(b);
                }
            }
            app.getSharedPreferences("gliss_user_dict", Context.MODE_PRIVATE)
                    .edit()
                    .putStringSet("custom_words", words)
                    .putStringSet("blocked_words", blocked)
                    .commit();
        } catch (JSONException e) {
            throw new IOException("Corrupted user dictionary JSON", e);
        }
    }

    private static byte[] readEntryBytes(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(4096);
        byte[] buf = new byte[4096];
        int total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > MAX_JSON_ENTRY_BYTES) {
                throw new IOException("Profile entry too large");
            }
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }
}
