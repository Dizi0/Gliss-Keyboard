package io.github.dizi0.gliss.settings;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** Children side by side, on as many lines as needed. */
final class FlowLayout extends ViewGroup {

    private final int gap;

    FlowLayout(Context context, int gap) {
        super(context);
        this.gap = gap;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        measureChildren(MeasureSpec.makeMeasureSpec(width - getPaddingLeft() - getPaddingRight(), MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        setMeasuredDimension(width, flow(width, false));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        flow(r - l, true);
    }

    /** Goes through the lines, placing the children or not; returns the height they take. */
    private int flow(int width, boolean place) {
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int x = getPaddingLeft();
        int y = getPaddingTop();
        int lineHeight = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            int w = child.getMeasuredWidth();
            int h = child.getMeasuredHeight();
            if (x > getPaddingLeft() && x + w > width - getPaddingRight()) {
                x = getPaddingLeft();
                y += lineHeight + gap;
                lineHeight = 0;
            }
            if (place) {
                int left = rtl ? width - x - w : x;
                child.layout(left, y, left + w, y + h);
            }
            x += w + gap;
            lineHeight = Math.max(lineHeight, h);
        }
        return y + lineHeight + getPaddingBottom();
    }
}
