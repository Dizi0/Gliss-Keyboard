package io.github.dizi0.gliss.prefs;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * User-defined text expansion shortcuts (e.g. "@@" -> email address, "omw" -> "On my way!").
 */
public final class TextShortcutsStore {

    public static final class Shortcut {
        public final String trigger;
        public final String expansion;

        public Shortcut(String trigger, String expansion) {
            this.trigger = trigger;
            this.expansion = expansion;
        }
    }

    private static final String PREFS = "gliss_text_shortcuts";
    private static final String KEY_LIST = "shortcuts";

    private static TextShortcutsStore instance;

    private final SharedPreferences prefs;
    private final Context appContext;
    private final Map<String, Shortcut> byKey = new LinkedHashMap<>();

    public static synchronized TextShortcutsStore get(Context context) {
        if (instance == null) {
            instance = new TextShortcutsStore(context.getApplicationContext());
        }
        return instance;
    }

    private TextShortcutsStore(Context app) {
        this.appContext = app;
        this.prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
    }

    public synchronized boolean add(String rawTrigger, String rawExpansion) {
        if (rawTrigger == null || rawExpansion == null) return false;
        String t = rawTrigger.trim();
        String e = rawExpansion.trim();
        if (t.isEmpty() || e.isEmpty()) return false;
        byKey.put(t.toLowerCase(Locale.ROOT), new Shortcut(t, e));
        save();
        return true;
    }

    public synchronized void remove(String trigger) {
        if (trigger == null) return;
        if (byKey.remove(trigger.trim().toLowerCase(Locale.ROOT)) != null) {
            save();
        }
    }

    public synchronized String findExpansion(String word) {
        if (word == null || word.isEmpty()) return null;
        Shortcut s = byKey.get(word.trim().toLowerCase(Locale.ROOT));
        return s != null ? resolveDynamic(s.expansion) : null;
    }

    private String resolveDynamic(String text) {
        if (text == null || text.indexOf('{') < 0) return text;
        String out = text;
        if (out.contains("{date}")) {
            String d = new SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(new Date());
            out = out.replace("{date}", d);
        }
        if (out.contains("{heure}") || out.contains("{time}")) {
            String t = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
            out = out.replace("{heure}", t).replace("{time}", t);
        }
        if (out.contains("{clip}")) {
            String clip = ClipboardStore.get(appContext).getPendingClip();
            out = out.replace("{clip}", clip != null ? clip : "");
        }
        return out;
    }

    public synchronized List<Shortcut> getAll() {
        return new ArrayList<>(byKey.values());
    }

    public synchronized void reload() {
        load();
    }

    private void load() {
        byKey.clear();
        String raw = prefs.getString(KEY_LIST, null);
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String t = o.optString("t", "").trim();
                String e = o.optString("e", "").trim();
                if (!t.isEmpty() && !e.isEmpty()) {
                    byKey.put(t.toLowerCase(Locale.ROOT), new Shortcut(t, e));
                }
            }
        } catch (JSONException ignored) {
        }
    }

    private void save() {
        JSONArray arr = new JSONArray();
        for (Shortcut s : byKey.values()) {
            try {
                arr.put(new JSONObject().put("t", s.trigger).put("e", s.expansion));
            } catch (JSONException ignored) {
            }
        }
        prefs.edit().putString(KEY_LIST, arr.toString()).apply();
    }
}
