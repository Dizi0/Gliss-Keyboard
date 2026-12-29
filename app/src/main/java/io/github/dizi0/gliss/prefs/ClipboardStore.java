package io.github.dizi0.gliss.prefs;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.PersistableBundle;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Local-only clipboard history with pinned snippets. Never records clips copied while a password or
 * incognito field is active, or when Android marks the clip as sensitive (EXTRA_IS_SENSITIVE on Android 13+).
 */
public final class ClipboardStore {

    public static final class Entry {
        public final String id;
        public final String text;
        public boolean pinned;
        public long ts;

        public Entry(String id, String text, boolean pinned, long ts) {
            this.id = id;
            this.text = text;
            this.pinned = pinned;
            this.ts = ts;
        }
    }

    private static final String PREFS = "gliss_clipboard";
    private static final String KEY_ITEMS = "items";
    private static final int MAX_UNPINNED = 25;
    private static final int MAX_ITEM_CHARS = 4000;

    private static ClipboardStore instance;

    private final Context appContext;
    private final SharedPreferences prefs;
    private final List<Entry> entries = new ArrayList<>();
    private String pendingClipText;
    private String consumedClipText;
    /** The clip seen in a private field: still on the clipboard later, it must not be recorded then. */
    private String privateClip;

    public static synchronized ClipboardStore get(Context context) {
        if (instance == null) {
            instance = new ClipboardStore(context.getApplicationContext());
        }
        return instance;
    }

    private ClipboardStore(Context app) {
        this.appContext = app;
        this.prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        load();
    }

    public synchronized List<Entry> getEntries() {
        List<Entry> out = new ArrayList<>(entries.size());
        for (Entry e : entries) {
            if (e.pinned) out.add(e);
        }
        for (Entry e : entries) {
            if (!e.pinned) out.add(e);
        }
        return out;
    }

    public synchronized void recordClip(String rawText) {
        if (rawText == null || rawText.trim().isEmpty()) return;
        String text = rawText.length() > MAX_ITEM_CHARS ? rawText.substring(0, MAX_ITEM_CHARS) : rawText;
        boolean alreadyTop = !entries.isEmpty() && entries.get(0).text.equals(text);
        if (!text.equals(consumedClipText)) {
            pendingClipText = text;
        }
        if (alreadyTop) return;
        boolean wasPinned = false;
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (entries.get(i).text.equals(text)) {
                wasPinned = entries.get(i).pinned;
                entries.remove(i);
            }
        }
        entries.add(0, new Entry(UUID.randomUUID().toString(), text, wasPinned, System.currentTimeMillis()));
        trimUnpinned();
        save();
    }

    /** Returns the latest copied text if it hasn't been pasted/dismissed from the bar yet. */
    public synchronized String getPendingClip() {
        return pendingClipText;
    }

    /** Marks {@code text} as pasted/dismissed so its bar chip disappears until a new clip arrives. */
    public synchronized void consumePendingClip(String text) {
        consumedClipText = text;
        if (text != null && text.equals(pendingClipText)) {
            pendingClipText = null;
        }
    }

    public synchronized void togglePin(String id) {
        for (Entry e : entries) {
            if (e.id.equals(id)) {
                e.pinned = !e.pinned;
                save();
                return;
            }
        }
    }

    public synchronized void remove(String id) {
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).id.equals(id)) {
                String removedText = entries.remove(i).text;
                if (removedText.equals(pendingClipText)) {
                    pendingClipText = null;
                }
                consumedClipText = removedText;
                save();
                wipeSystemClipboardIfMatches(removedText);
                return;
            }
        }
    }

    public synchronized void clearUnpinned() {
        List<String> removed = new ArrayList<>();
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (!entries.get(i).pinned) {
                removed.add(entries.remove(i).text);
            }
        }
        if (pendingClipText != null && removed.contains(pendingClipText)) {
            consumedClipText = pendingClipText;
            pendingClipText = null;
        }
        save();
        for (String t : removed) {
            if (wipeSystemClipboardIfMatches(t)) break;
        }
    }

    /** Clears Android's primary clip if it still holds {@code text}, preventing re-capture loops. */
    private boolean wipeSystemClipboardIfMatches(String text) {
        if (text == null) return false;
        try {
            ClipboardManager cm = (ClipboardManager) appContext.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return false;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return false;
            CharSequence cs = clip.getItemAt(0).coerceToText(appContext);
            if (cs != null && text.equals(cs.toString())) {
                if (Build.VERSION.SDK_INT >= 28) {
                    cm.clearPrimaryClip();
                } else {
                    cm.setPrimaryClip(ClipData.newPlainText("", ""));
                }
                return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /** Captures the current primary clip if it is non-sensitive text. */
    public void captureFromSystem(Context context, boolean privateField) {
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip()) return;
        ClipDescription desc = cm.getPrimaryClipDescription();
        if (Build.VERSION.SDK_INT >= 33 && desc != null) {
            PersistableBundle extras = desc.getExtras();
            if (extras != null && extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)) {
                return;
            }
        }
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return;
        CharSequence cs = clip.getItemAt(0).coerceToText(context);
        if (cs != null && cs.length() > 0) {
            // The time tells a new copy of the same text from the private one (Android 8+).
            String id = (Build.VERSION.SDK_INT >= 26 && desc != null ? desc.getTimestamp() + ":" : "") + cs;
            if (privateField) {
                privateClip = id;
                return;
            }
            if (id.equals(privateClip)) return;
            recordClip(cs.toString());
        }
    }

    private void trimUnpinned() {
        int unpinned = 0;
        for (int i = 0; i < entries.size(); i++) {
            if (!entries.get(i).pinned) {
                unpinned++;
                if (unpinned > MAX_UNPINNED) {
                    entries.remove(i--);
                }
            }
        }
    }

    private void load() {
        entries.clear();
        String raw = prefs.getString(KEY_ITEMS, null);
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                entries.add(new Entry(
                        o.optString("id", UUID.randomUUID().toString()),
                        o.getString("t"),
                        o.optBoolean("p", false),
                        o.optLong("ts", 0L)));
            }
        } catch (JSONException ignored) {
        }
    }

    private void save() {
        JSONArray arr = new JSONArray();
        for (Entry e : entries) {
            try {
                arr.put(new JSONObject()
                        .put("id", e.id)
                        .put("t", e.text)
                        .put("p", e.pinned)
                        .put("ts", e.ts));
            } catch (JSONException ignored) {
            }
        }
        prefs.edit().putString(KEY_ITEMS, arr.toString()).apply();
    }
}
