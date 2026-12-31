package dev.droptv;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Ui {
    static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static LinearLayout row(Context c, Drawable icon, String title, String sub, boolean grid, boolean on) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(grid ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        row.setGravity(grid ? Gravity.CENTER_HORIZONTAL : Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 8), dp(c, 10), dp(c, 8), dp(c, 10));
        if (on) row.setBackgroundResource(R.drawable.bg_soft);
        ImageView image = new ImageView(c);
        image.setImageDrawable(icon);
        row.addView(image, dp(c, grid ? 48 : 40), dp(c, grid ? 48 : 40));
        LinearLayout text = new LinearLayout(c);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(grid ? 0 : dp(c, 14), grid ? dp(c, 6) : 0, 0, 0);
        text.addView(line(c, title, 15, R.color.ink, grid));
        if (!grid) text.addView(line(c, sub, 12, R.color.muted, false));
        row.addView(text, -1, -2);
        return row;
    }

    private static TextView line(Context c, String value, int size, int color, boolean grid) {
        TextView t = new TextView(c);
        t.setText(value);
        t.setTextSize(grid ? 12 : size);
        t.setTextColor(c.getColor(color));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        if (grid) t.setGravity(Gravity.CENTER);
        return t;
    }
}
