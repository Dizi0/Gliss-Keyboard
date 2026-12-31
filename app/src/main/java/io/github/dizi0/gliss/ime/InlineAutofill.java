package io.github.dizi0.gliss.ime;

import android.annotation.TargetApi;
import android.content.Context;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.util.Size;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InlineSuggestion;
import android.view.inputmethod.InlineSuggestionInfo;
import android.view.inputmethod.InlineSuggestionsRequest;
import android.view.inputmethod.InlineSuggestionsResponse;
import android.widget.inline.InlinePresentationSpec;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The logins of the user's password manager in the bar (Android 11 and later). Android draws each
 * chip itself in a surface of its own and fills the field when it is tapped: the keyboard only
 * gives them room, it is never told what they say.
 */
@TargetApi(30)
final class InlineAutofill {

    // Names of androidx.autofill's inline style, version 1: what password managers and Android's
    // own chip renderer look for. Written here rather than adding the library for a few strings.
    private static final String VERSIONS_KEY = "androidx.autofill.inline.ui.version:key";
    private static final String VERSION_1 = "androidx.autofill.inline.ui.version:v1";
    private static final int MAX = 5;
    static final int CHIP_HEIGHT_DP = 34;

    /** Grows with each answer: chips still being drawn for an older one are dropped. */
    private int answer;

    /** What the bar can show: up to five chips of its height, in the colours of the theme. */
    static InlineSuggestionsRequest request(Context context, KeyboardTheme theme) {
        float d = context.getResources().getDisplayMetrics().density;
        int height = Math.round(CHIP_HEIGHT_DP * d);
        InlinePresentationSpec spec = new InlinePresentationSpec.Builder(
                new Size(Math.round(32 * d), height), new Size(Math.round(260 * d), height))
                .setStyle(style(context, theme, d)).build();
        return new InlineSuggestionsRequest.Builder(Collections.singletonList(spec))
                .setMaxSuggestionCount(MAX).build();
    }

    private static Bundle style(Context context, KeyboardTheme theme, float d) {
        Bundle chip = new Bundle();
        chip.putBoolean("view_style", true);
        chip.putParcelable("background", Icon.createWithResource(context, R.drawable.autofill_chip));
        int side = Math.round(12 * d);
        chip.putIntArray("padding", new int[] {side, 0, side, 0});

        Bundle v1 = new Bundle();
        v1.putBoolean("style_v1", true);
        v1.putBundle("chip_style", chip);
        v1.putBundle("title_style", text(theme.boardTextColor, 14f));
        v1.putBundle("subtitle_style", text(theme.boardHintColor, 12f));

        Bundle all = new Bundle();
        all.putStringArrayList(VERSIONS_KEY, new ArrayList<>(Collections.singletonList(VERSION_1)));
        all.putBundle(VERSION_1, v1);
        return all;
    }

    private static Bundle text(int color, float sp) {
        Bundle b = new Bundle();
        b.putBoolean("text_view_style", true);
        b.putInt("text_color", color);
        b.putFloat("text_size", sp);
        return b;
    }

    /** Has the chips drawn and puts them in the bar once they are all there. */
    void show(InlineSuggestionsResponse response, Context context, CandidatesBarView bar) {
        final int mine = ++answer;
        List<InlineSuggestion> wanted = new ArrayList<>();
        for (InlineSuggestion s : response.getInlineSuggestions()) {
            // The other source is the phone's assistant (ready-made replies): messaging apps have theirs.
            if (InlineSuggestionInfo.SOURCE_AUTOFILL.equals(s.getInfo().getSource())) wanted.add(s);
        }
        if (wanted.isEmpty()) {
            bar.setAutofill(Collections.emptyList(), null);
            return;
        }
        Size size = new Size(ViewGroup.LayoutParams.WRAP_CONTENT,
                Math.round(CHIP_HEIGHT_DP * context.getResources().getDisplayMetrics().density));
        View[] chips = new View[wanted.size()];
        int[] left = {wanted.size()};
        for (int i = 0; i < chips.length; i++) {
            final int at = i;
            wanted.get(i).inflate(context, size, context.getMainExecutor(), view -> {
                chips[at] = view;
                if (--left[0] > 0 || mine != answer) return;
                List<View> row = new ArrayList<>();
                View pinned = null;  // the password manager's own button: always at the end
                for (int k = 0; k < chips.length; k++) {
                    if (chips[k] == null) continue;
                    if (wanted.get(k).getInfo().isPinned()) pinned = chips[k];
                    else row.add(chips[k]);
                }
                bar.setAutofill(row, pinned);
            });
        }
    }

    /** Another field: nothing left to show from the last one. */
    void clear(CandidatesBarView bar) {
        answer++;
        if (bar != null) bar.setAutofill(Collections.emptyList(), null);
    }
}
