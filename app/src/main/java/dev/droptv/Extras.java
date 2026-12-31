package dev.droptv;

import android.app.Activity;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/** Remote control, typing, and copying things from the TV to the phone. */
final class Extras {
    static void remote(Activity a, TransferService s) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), 0);
        GridLayout pad = new GridLayout(a);
        pad.setColumnCount(3);
        String[] labels = {"Power", "▲", "Menu", "◀", "OK", "▶", "Back", "▼", "Home",
                "Vol −", "Mute", "Vol +", "⏮", "⏯", "⏭"};
        int[] codes = {26, 19, 82, 21, 23, 22, 4, 20, 3, 25, 164, 24, 88, 85, 87};
        int width = (Math.min(a.getResources().getConfiguration().screenWidthDp - 32, 440) - 40) / 3;
        for (int i = 0; i < labels.length; i++) {
            int code = codes[i];
            pad.addView(button(a, labels[i], () -> s.run("input keyevent " + code, out -> {})),
                    Ui.dp(a, width), Ui.dp(a, 52));
        }
        EditText text = new EditText(a);
        text.setHint("Type on the TV");
        text.setSingleLine(true);
        text.setTextColor(a.getColor(R.color.ink));
        text.setHintTextColor(a.getColor(R.color.hint));
        box.addView(pad);
        box.addView(text, -1, -2);
        LinearLayout row = new LinearLayout(a);
        row.addView(button(a, "Send text", () -> {
            String value = text.getText().toString();
            if (!value.matches("[\\x20-\\x7E]+")) {
                text.setError("Only English letters, numbers and symbols");
                return;
            }
            String quoted = value.replace(" ", "%s").replace("'", "'\\''");
            s.run("input text '" + quoted + "'", out -> text.setText(""));
        }), 0, -2);
        row.addView(button(a, "⌫", () -> s.run("input keyevent 67", out -> {})), 0, -2);
        row.addView(button(a, "Enter", () -> s.run("input keyevent 66", out -> {})), 0, -2);
        for (int i = 0; i < row.getChildCount(); i++) {
            ((LinearLayout.LayoutParams) row.getChildAt(i).getLayoutParams()).weight = 1;
        }
        box.addView(row);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        Dialogs.show(Dialogs.prompt(a, "Remote", null).setView(scroll)
                .setNegativeButton("Close", null));
    }

    private static Button button(Activity a, String label, Runnable action) {
        Button b = new Button(a);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(a.getColor(R.color.accent));
        b.setBackgroundResource(R.drawable.secondary);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    /** Saves a command's binary output to Downloads/DropTV on the phone. */
    static void save(Activity a, TransferService s, String command, String name, String type) {
        try {
            OutputStream out;
            Uri uri = null;
            String where;
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, type);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/DropTV");
                uri = a.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) throw new IOException("Could not create the file.");
                out = a.getContentResolver().openOutputStream(uri);
                where = "Downloads/DropTV/" + name;
            } else {
                File file = new File(a.getExternalFilesDir(null), name);
                out = new FileOutputStream(file);
                where = file.getPath();
            }
            Uri created = uri;
            s.download(command, out, error -> {
                if (!error.isEmpty() && created != null) {
                    a.getContentResolver().delete(created, null, null);
                }
                if (!a.isFinishing()) {
                    Dialogs.notice(a, error.isEmpty() ? "Saved" : "Couldn’t save",
                            error.isEmpty() ? where : error);
                }
            });
        } catch (IOException | RuntimeException e) {
            Dialogs.notice(a, "Couldn’t save", String.valueOf(e.getMessage()));
        }
    }
}
