package dev.droptv;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Full-screen remote. Icons are drawn here, so there are no image files to import. */
final class Remote {
    private static final int BG = 0xFF0E0F16, ACCENT = 0xFF8B74FF, WHITE = 0xFFE9E8F5;
    private final Activity a;
    private final TransferService s;

    private Remote(Activity a, TransferService s) {
        this.a = a;
        this.s = s;
    }

    static void show(Activity a, TransferService s) {
        if (s != null) new Remote(a, s).open();
    }

    private static final String STREAMIX = "org.mayweb.streamix";
    private static final String STREAMIX_SITE = "https://app.streamix-app.online";
    private static final String DEFAULT_KEYS = "7 Streamix|" + STREAMIX + "\n"
            + "YouTube|com.google.android.youtube.tv\n"
            + "Prime Video|com.amazon.amazonvideo.livingroom\n"
            + "Apple TV|com.apple.atve.androidtv.appletv\n"
            + "Netflix|com.netflix.ninja\n"
            + "Disney+|com.disney.disneyplus";
    private LinearLayout keys;
    private TextView header_name;
    private String tvName;
    private boolean swipe;

    private void open() {
        Dialog dialog = new Dialog(a, android.R.style.Theme_Material_NoActionBar) {
            @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
                int code = event.getKeyCode();
                boolean up = code == android.view.KeyEvent.KEYCODE_VOLUME_UP;
                if (on("volume", false) && (up || code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)) {
                    if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) key(up ? 24 : 25);
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        LinearLayout body = column();
        body.setBackgroundColor(BG);
        body.setPadding(dp(16), dp(8), dp(16), dp(8));

        LinearLayout header = line();
        header.addView(round("close", WHITE, dialog::dismiss), dp(52), dp(52));
        TextView name = new TextView(a);
        String tv = TvStore.label(a, s.address, s.model);
        name.setText(tv);
        name.setTextColor(WHITE);
        name.setTextSize(12);
        name.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        name.setMaxLines(2);
        name.setGravity(Gravity.CENTER);
        name.setBackground(surface(dp(12)));
        LinearLayout.LayoutParams middleName = new LinearLayout.LayoutParams(0, dp(52), 1);
        middleName.setMargins(dp(10), 0, dp(10), 0);
        header.addView(name, middleName);
        header.addView(round("settings", WHITE, this::settings), dp(52), dp(52));
        View gap = new View(a);
        header.addView(gap, dp(8), 1);
        header.addView(round("power", 0xFF46D7A3, () -> key(26)), dp(52), dp(52));
        body.addView(header, -1, -2);
        header_name = name;
        tvName = tv;
        showActive();

        keys = column();
        body.addView(keys, -1, -2);
        fillKeys();

        LinearLayout media = line();
        add(media, round("rewind", WHITE, () -> key(88)), 48);
        add(media, round("play", ACCENT, () -> key(85)), 48);
        add(media, round("forward", WHITE, () -> key(87)), 48);
        add(media, round("mute", WHITE, () -> key(164)), 48);
        body.addView(media, -1, -2);

        FrameLayout stage = new FrameLayout(a);
        Pad pad = new Pad(a);
        LinearLayout numbers = numbers();
        stage.addView(pad);
        stage.addView(numbers);
        LinearLayout letters = letters();
        stage.addView(letters);
        LinearLayout tabs = line();
        tabs.setBackground(surface(dp(14)));
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        String[] modes = {"D-PAD", "123", "ABC", "SWIPE"};
        TextView[] tab = new TextView[4];
        for (int i = 0; i < 4; i++) {
            int mode = i;
            tab[i] = new TextView(a);
            tab[i].setText(modes[i]);
            tab[i].setTextColor(WHITE);
            tab[i].setGravity(Gravity.CENTER);
            tab[i].setOnClickListener(v -> {
                swipe = mode == 3;
                pad.setVisibility(mode == 1 || mode == 2 ? View.GONE : View.VISIBLE);
                letters.setVisibility(mode == 2 ? View.VISIBLE : View.GONE);
                numbers.setVisibility(mode == 1 ? View.VISIBLE : View.GONE);
                pad.invalidate();
                for (int j = 0; j < 4; j++) tab[j].setBackground(j == mode ? surface(dp(10)) : null);
            });
            tabs.addView(tab[i], new LinearLayout.LayoutParams(0, dp(36), 1));
        }
        tab[0].performClick();
        LinearLayout.LayoutParams tabPlace = new LinearLayout.LayoutParams(-1, -2);
        tabPlace.setMargins(0, dp(8), 0, 0);
        body.addView(tabs, tabPlace);
        body.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bottom = line();
        bottom.addView(rocker("plus", "VOL", "minus", 24, 25), dp(58), dp(152));
        LinearLayout grid = column();
        LinearLayout one = line(), two = line();
        add(one, round("back", WHITE, () -> key(4)), 54);
        add(one, round("home", WHITE, () -> key(3)), 54);
        add(one, round("keyboard", WHITE, this::keyboard), 54);
        add(two, round("apps", WHITE, () -> key(187)), 54);
        add(two, round("menu", WHITE, () -> key(82)), 54);
        add(two, round("source", WHITE, () -> key(178)), 54);
        grid.addView(one, -1, dp(72));
        grid.addView(two, -1, dp(72));
        bottom.addView(grid, new LinearLayout.LayoutParams(0, -2, 1));
        bottom.addView(rocker("up", "CH", "down", 166, 167), dp(58), dp(152));
        body.addView(bottom, -1, -2);

        decorate(body);
        body.setKeepScreenOn(on("awake", false));
        screen = body;
        FrameLayout frame = new FrameLayout(a);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(body);
        frame.addView(volumePanel(), new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        s.run("media volume --stream 3 --get", this::readVolume);
        dialog.setContentView(frame);
        // Start the helper now so the first button press is already fast.
        s.press(0, out -> {});
        dialog.show();
        dialog.getWindow().setLayout(-1, -1);
    }

    private LinearLayout numbers() {
        LinearLayout box = column();
        box.setGravity(Gravity.CENTER);
        String[][] rows = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"⌫", "0", "OK"}};
        for (String[] labels : rows) {
            LinearLayout row = line();
            for (String label : labels) {
                int code = label.equals("⌫") ? 67 : label.equals("OK") ? 23 : 7 + Integer.parseInt(label);
                TextView v = new TextView(a);
                v.setText(label);
                v.setTextSize(22);
                v.setTextColor(WHITE);
                v.setGravity(Gravity.CENTER);
                v.setBackground(surface(dp(14)));
                v.setOnClickListener(x -> key(code));
                if (code == 67) v.setTag(code);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
                p.setMargins(dp(5), dp(5), dp(5), dp(5));
                row.addView(v, p);
            }
            box.addView(row, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        return box;
    }

    /** A QWERTY keyboard that types straight into the selected box on the TV. */
    private LinearLayout letters() {
        LinearLayout box = column();
        box.setPadding(0, dp(6), 0, dp(6));
        String[] rows = {"q w e r t y u i o p", "a s d f g h j k l",
                "z x c v b n m ⌫", "@ . - / Space , Enter"};
        for (String keysInRow : rows) {
            LinearLayout row = line();
            row.setGravity(Gravity.CENTER);
            for (String label : keysInRow.split(" ")) {
                int code = code(label);
                TextView v = new TextView(a);
                v.setText(label);
                v.setTextSize(label.length() > 1 ? 13 : 18);
                v.setTextColor(WHITE);
                v.setGravity(Gravity.CENTER);
                v.setBackground(surface(dp(8)));
                v.setOnClickListener(x -> key(code));
                if (code == 67) v.setTag(code);
                float weight = label.equals("Space") ? 3f : label.equals("Enter") ? 1.8f : 1f;
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, weight);
                p.setMargins(dp(2), dp(3), dp(2), dp(3));
                row.addView(v, p);
            }
            box.addView(row, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        return box;
    }

    private static int code(String label) {
        if (label.equals("Space")) return 62;
        if (label.equals("Enter")) return 66;
        if (label.equals("⌫")) return 67;
        char c = label.charAt(0);
        if (c >= 'a' && c <= 'z') return 29 + c - 'a';
        if (c >= '0' && c <= '9') return 7 + c - '0';
        return c == '@' ? 77 : c == '.' ? 56 : c == '-' ? 69 : c == '/' ? 76 : 55;
    }

    /** Your own PNG (res/drawable/logo_youtube and so on), else the icon of the phone's app. */
    private Drawable logo(String label, String target) {
        String name = "logo_" + label.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]", "");
        int id = a.getResources().getIdentifier(name, "drawable", a.getPackageName());
        if (id != 0) return a.getDrawable(id);
        // Phone versions of some apps use a different package name from the TV versions.
        String phone = target.equals("com.google.android.youtube.tv") ? "com.google.android.youtube"
                : target.equals("com.netflix.ninja") ? "com.netflix.mediaclient"
                : target.equals("com.amazon.amazonvideo.livingroom")
                        ? "com.amazon.avod.thirdpartyclient" : target;
        try {
            return a.getPackageManager().getApplicationIcon(phone);
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private java.util.List<String> saved() {
        java.util.List<String> list = new java.util.ArrayList<>();
        String value = a.getSharedPreferences("tv", 0).getString("remote.keys2", DEFAULT_KEYS);
        for (String entry : value.split("\n")) if (entry.contains("|")) list.add(entry);
        return list;
    }

    private void store(java.util.List<String> list) {
        a.getSharedPreferences("tv", 0).edit()
                .putString("remote.keys2", android.text.TextUtils.join("\n", list)).apply();
        fillKeys();
    }

    /** Three app keys per row, followed by the Add key. Hold a key to remove it. */
    private void fillKeys() {
        keys.removeAllViews();
        java.util.List<String> list = saved();
        LinearLayout row = null;
        for (int i = 0; i < list.size(); i++) {
            if (i % 3 == 0) {
                row = line();
                keys.addView(row);
            }
            String entry = list.get(i);
            String label = entry.substring(0, entry.indexOf('|'));
            String target = entry.substring(entry.indexOf('|') + 1);
            TextView v = new TextView(a);
            v.setText(label);
            v.setTextColor(WHITE);
            v.setTextSize(12);
            v.setMaxLines(2);
            v.setGravity(Gravity.CENTER_VERTICAL);
            v.setPadding(dp(10), 0, dp(8), 0);
            v.setBackground(surface(dp(14)));
            Drawable icon = logo(label, target);
            if (icon != null) {
                icon.setBounds(0, 0, dp(30), dp(30));
                v.setCompoundDrawables(null, null, icon, null);
                v.setCompoundDrawablePadding(dp(4));
            } else {
                v.setGravity(Gravity.CENTER);
            }
            v.setOnClickListener(x -> launch(target));
            v.setOnLongClickListener(x -> {
                Dialogs.show(Dialogs.prompt(a, "Remove key?", label)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton("Remove", (d, w) -> {
                            list.remove(entry);
                            store(list);
                        }));
                return true;
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(list.size() > 6 ? 40 : 50), 1);
            p.setMargins(dp(3), dp(3), dp(3), dp(3));
            row.addView(v, p);
        }
        for (int i = row == null ? 3 : row.getChildCount(); i < 3; i++) {
            row.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));
        }
        decorate(keys);
    }

    /** Shows the app in front on the TV by its name and icon. */
    private void showActive() {
        s.run("dumpsys window | grep mCurrentFocus", out -> {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("([A-Za-z0-9_.]+)/").matcher(out);
            if (!m.find()) return;
            String id = m.group(1);
            String label = appName(id);
            android.text.SpannableStringBuilder text = new android.text.SpannableStringBuilder(
                    tvName + "\nActive: " + label);
            Drawable icon = logo(label, id);
            if (icon != null) {
                icon.setBounds(0, 0, dp(16), dp(16));
                text.append("   ");
                text.setSpan(new android.text.style.ImageSpan(icon), text.length() - 1, text.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            header_name.setText(text);
        });
    }

    private String appName(String id) {
        for (String entry : saved()) {
            if (entry.endsWith("|" + id)) return entry.substring(0, entry.indexOf('|'));
        }
        try {
            return a.getPackageManager().getApplicationLabel(
                    a.getPackageManager().getApplicationInfo(id, 0)).toString();
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            // Not installed on the phone: use the last meaningful part of the package name.
            String[] parts = id.split("\\.");
            int last = parts.length - 1;
            if (last > 0 && parts[last].equals("tv")) last--;
            return parts[last].substring(0, 1).toUpperCase(java.util.Locale.ROOT)
                    + parts[last].substring(1);
        }
    }

    private void launch(String target) {
        String command;
        if (target.startsWith("https://")) {
            command = "am start -a android.intent.action.VIEW -d '" + target + "'";
        } else {
            String start = "monkey -p " + target + " -c android.intent.category.";
            command = start + "LEANBACK_LAUNCHER 1 || " + start + "LAUNCHER 1";
        }
        s.run(command, out -> {
            // Give the TV a moment to switch before reading which app is in front.
            timer.postDelayed(this::showActive, 1500);
            boolean ok = target.startsWith("https://") ? !out.contains("Error")
                    : out.contains("Events injected: 1");
            if (!ok && target.equals(STREAMIX)) {
                Toast.makeText(a, "Streamix isn’t installed. Opening its site", Toast.LENGTH_LONG).show();
                launch(STREAMIX_SITE);
            } else if (!ok) {
                Toast.makeText(a, target.startsWith("https://") ? "The TV needs a web browser"
                        : "That app isn’t on the TV", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void addKey() {
        s.run("pm list packages -3", out -> {
            java.util.List<String> ids = new java.util.ArrayList<>();
            for (String line : out.split("\\r?\\n")) {
                String id = line.replace("package:", "").trim();
                if (line.startsWith("package:") && id.matches("[A-Za-z0-9_.]+")) ids.add(id);
            }
            Dialogs.show(Dialogs.prompt(a, "Add a TV app", null)
                    .setItems(ids.toArray(new String[0]), (d, i) -> {
                        String id = ids.get(i);
                        String label = id.substring(id.lastIndexOf('.') + 1);
                        try {
                            label = a.getPackageManager().getApplicationLabel(
                                    a.getPackageManager().getApplicationInfo(id, 0)).toString();
                        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
                            // Not on the phone, so keep the short package name.
                        }
                        java.util.List<String> list = saved();
                        list.add(label.replace("|", " ") + "|" + id);
                        store(list);
                    })
                    .setNegativeButton(R.string.cancel, null));
        });
    }

    private final android.os.Handler timer = new android.os.Handler(android.os.Looper.getMainLooper());
    private View screen;
    private Runnable repeating;
    private boolean repeated, waiting;

    private android.content.SharedPreferences prefs() {
        return a.getSharedPreferences("tv", 0);
    }

    private boolean on(String name, boolean fallback) {
        return prefs().getBoolean("rc." + name, fallback);
    }

    private int number(String name, int fallback) {
        return prefs().getInt("rc." + name, fallback);
    }

    private static android.media.AudioTrack click;

    /** A short synthesized "tock", so there is no sound file to import. */
    private void sound() {
        if (!on("sound", true)) return;
        try {
            if (click == null) {
                short[] data = new short[1100];
                java.util.Random noise = new java.util.Random(7);
                for (int i = 0; i < data.length; i++) {
                    double wave = Math.sin(i * 2 * Math.PI * 1700 / 44100) + 0.6 * (noise.nextDouble() - 0.5);
                    data[i] = (short) (wave * Math.exp(-i / 130.0) * 14000);
                }
                click = new android.media.AudioTrack(android.media.AudioManager.STREAM_MUSIC, 44100,
                        android.media.AudioFormat.CHANNEL_OUT_MONO,
                        android.media.AudioFormat.ENCODING_PCM_16BIT, data.length * 2,
                        android.media.AudioTrack.MODE_STATIC);
                click.write(data, 0, data.length);
            } else {
                click.stop();
                click.reloadStaticData();
            }
            click.play();
        } catch (RuntimeException e) {
            click = null; // Audio is unavailable; the press still works.
        }
    }

    private void buzz(View v) {
        sound();
        int level = number("haptic", 1);
        if (level == 0) return;
        try {
            android.os.Vibrator motor = (android.os.Vibrator)
                    a.getSystemService(android.content.Context.VIBRATOR_SERVICE);
            motor.vibrate(android.os.VibrationEffect.createOneShot(level == 1 ? 25 : 55,
                    level == 1 ? 120 : 255));
        } catch (SecurityException e) {
            // VIBRATE permission is missing from the manifest.
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS,
                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING);
        }
    }

    private void shrink(View v, boolean down) {
        if (!on("animation", true)) return;
        float scale = down ? 0.9f : 1f;
        v.animate().scaleX(scale).scaleY(scale).alpha(down ? 0.7f : 1f).setDuration(90).start();
    }

    private void startRepeat(int code) {
        stopRepeat();
        repeated = false;
        if (!on("repeat", true)) return;
        repeating = new Runnable() {
            @Override public void run() {
                if (screen == null || !screen.isAttachedToWindow()) return;
                repeated = true;
                // Never queue a repeat while the TV is still handling the last press.
                if (!waiting) key(code);
                timer.postDelayed(this, number("speed", 300));
            }
        };
        timer.postDelayed(repeating, number("delay", 500));
    }

    private void stopRepeat() {
        if (repeating != null) timer.removeCallbacks(repeating);
        repeating = null;
    }

    /** Gives every clickable view the same vibration, press animation and hold behavior. */
    private void decorate(View view) {
        if (view.hasOnClickListeners()) {
            view.setOnTouchListener((v, e) -> {
                int action = e.getAction();
                if (action == MotionEvent.ACTION_DOWN) {
                    buzz(v);
                    shrink(v, true);
                    if (v.getTag() instanceof Integer) startRepeat((Integer) v.getTag());
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    shrink(v, false);
                    stopRepeat();
                    if (repeated) {
                        repeated = false;
                        v.setPressed(false);
                        return true;
                    }
                }
                return false;
            });
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) decorate(group.getChildAt(i));
        }
    }

    /** Sends a button press, following the user's mapping for that button. */
    private void key(int code) {
        String mapped = prefs().getString("rc.map." + code, "");
        if (mapped.startsWith("app:")) {
            launch(mapped.substring(4));
            return;
        }
        int sent = mapped.isEmpty() ? code : Integer.parseInt(mapped);
        if ((sent == 24 || sent == 25) && volumeMax > 0) {
            int wanted = volume + (sent == 24 ? 1 : -1);
            if (keysIgnored) {
                changeVolume(wanted);
                return;
            }
            // Fast path: press through the helper now, and check the real level afterwards.
            if (!checking) before = volume;
            checking = true;
            showVolume(wanted);
            timer.removeCallbacks(checkVolume);
            timer.postDelayed(checkVolume, 800);
        }
        waiting = true;
        s.press(sent, out -> {
            waiting = false;
            if (out.startsWith("Error:")) Toast.makeText(a, out, Toast.LENGTH_SHORT).show();
        });
    }

    private LinearLayout volumePanel;
    private android.widget.SeekBar volumeBar;
    private TextView volumeText;
    private int volume, volumeMax, volumeSent = -1;
    private boolean volumeBusy;
    private final Runnable hideVolume = () -> volumePanel.setVisibility(View.GONE);

    /** The TV's media volume, shown on the phone while it changes. */
    private View volumePanel() {
        volumePanel = column();
        volumePanel.setBackground(surface(dp(18)));
        volumePanel.setPadding(dp(16), dp(12), dp(16), dp(14));
        volumePanel.setElevation(dp(12));
        volumePanel.setVisibility(View.GONE);
        volumeText = new TextView(a);
        volumeText.setTextColor(WHITE);
        volumeText.setTextSize(15);
        volumeBar = new android.widget.SeekBar(a);
        volumeBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar bar, int value, boolean user) {
                if (user) changeVolume(value);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar bar) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar bar) {}
        });
        volumePanel.addView(volumeText);
        volumePanel.addView(volumeBar, -1, dp(40));
        return volumePanel;
    }

    private void readVolume(String out) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("volume is (\\d+) in range \\[\\d+\\.\\.(\\d+)\\]").matcher(out);
        if (!m.find()) return; // Volume buttons then act as ordinary TV keys.
        volume = Integer.parseInt(m.group(1));
        volumeMax = Integer.parseInt(m.group(2));
        volumeBar.setMax(volumeMax);
        volumeBar.setProgress(volume);
    }

    private boolean checking, keysIgnored;
    private int before;
    private final Runnable checkVolume = () -> verifyVolume();

    private void verifyVolume() {
        s.run("media volume --stream 3 --get", out -> {
            int wanted = volume;
            readVolume(out);
            checking = false;
            // If the level never moved, this TV ignores volume keys, so set it directly.
            if (volume == before && wanted != before) {
                keysIgnored = true;
                volumeSent = -1;
                changeVolume(wanted);
            } else {
                showVolume(volume);
            }
        });
    }

    private void changeVolume(int level) {
        showVolume(level);
        sendVolume();
    }

    private void showVolume(int level) {
        volume = Math.max(0, Math.min(volumeMax, level));
        volumeBar.setProgress(volume);
        volumeText.setText("TV volume  " + volume + " / " + volumeMax);
        volumePanel.setVisibility(View.VISIBLE);
        timer.removeCallbacks(hideVolume);
        timer.postDelayed(hideVolume, 2500);
    }

    /** Only one command runs at a time, and the newest level is always sent last. */
    private void sendVolume() {
        if (volumeBusy || volume == volumeSent) return;
        volumeBusy = true;
        volumeSent = volume;
        s.run("media volume --show --stream 3 --set " + volume, out -> {
            volumeBusy = false;
            if (out.startsWith("Error:")) {
                volumeSent = -1;
                Toast.makeText(a, out, Toast.LENGTH_SHORT).show();
                return;
            }
            sendVolume();
        });
    }

    private void choose(String title, String[] items, java.util.function.IntConsumer picked) {
        Dialogs.show(Dialogs.prompt(a, title, null).setItems(items, (d, i) -> picked.accept(i))
                .setNegativeButton("Close", null));
    }

    private void settings() {
        String[] levels = {"Off", "Light", "Strong"};
        int[] delays = {300, 500, 800}, speeds = {150, 300, 500};
        String[] items = {
                "Vibration: " + levels[number("haptic", 1)],
                "Press animation: " + (on("animation", true) ? "On" : "Off"),
                "Hold to repeat: " + (on("repeat", true) ? "On" : "Off"),
                "Repeat starts after: " + number("delay", 500) + " ms",
                "Repeat every: " + number("speed", 300) + " ms",
                "Phone volume keys control TV: " + (on("volume", false) ? "On" : "Off"),
                "Keep phone screen on: " + (on("awake", false) ? "On" : "Off"),
                "Click sound: " + (on("sound", true) ? "On" : "Off"),
                "Add app key", "Map buttons", "Reset remote settings"};
        choose("Remote settings", items, i -> {
            android.content.SharedPreferences.Editor edit = prefs().edit();
            if (i == 0) edit.putInt("rc.haptic", (number("haptic", 1) + 1) % 3);
            else if (i == 1) edit.putBoolean("rc.animation", !on("animation", true));
            else if (i == 2) edit.putBoolean("rc.repeat", !on("repeat", true));
            else if (i == 3) edit.putInt("rc.delay", next(delays, number("delay", 500)));
            else if (i == 4) edit.putInt("rc.speed", next(speeds, number("speed", 300)));
            else if (i == 5) edit.putBoolean("rc.volume", !on("volume", false));
            else if (i == 6) edit.putBoolean("rc.awake", !on("awake", false));
            else if (i == 7) edit.putBoolean("rc.sound", !on("sound", true));
            else if (i == 8) {
                // Three rows is the most that fits without scrolling.
                if (saved().size() < 9) addKey();
                else Toast.makeText(a, "Hold a key to remove one first", Toast.LENGTH_SHORT).show();
                return;
            } else if (i == 9) {
                mapping();
                return;
            } else {
                for (String name : prefs().getAll().keySet()) {
                    if (name.startsWith("rc.")) edit.remove(name);
                }
            }
            edit.apply();
            screen.setKeepScreenOn(on("awake", false));
            settings();
        });
    }

    private static int next(int[] values, int current) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) return values[(i + 1) % values.length];
        }
        return values[0];
    }

    private void mapping() {
        String[] names = {"Power", "Up", "Down", "Left", "Right", "OK", "Back", "Home", "Menu",
                "Recent apps", "Source", "Volume up", "Volume down", "Mute", "Channel up",
                "Channel down", "Previous", "Play / pause", "Next"};
        int[] codes = {26, 19, 20, 21, 22, 23, 4, 3, 82, 187, 178, 24, 25, 164, 166, 167, 88, 85, 87};
        String[] items = new String[names.length];
        for (int i = 0; i < names.length; i++) {
            boolean changed = prefs().contains("rc.map." + codes[i]);
            items[i] = names[i] + (changed ? "  •  Changed" : "");
        }
        choose("Which button?", items, button -> {
            java.util.List<String> labels = new java.util.ArrayList<>();
            java.util.List<String> values = new java.util.ArrayList<>();
            labels.add("Default");
            values.add("");
            for (int i = 0; i < codes.length; i++) {
                labels.add("Act as " + names[i]);
                values.add(String.valueOf(codes[i]));
            }
            for (String entry : saved()) {
                String target = entry.substring(entry.indexOf('|') + 1);
                if (target.isEmpty()) continue;
                labels.add("Open " + entry.substring(0, entry.indexOf('|')));
                values.add("app:" + target);
            }
            choose(names[button] + " does…", labels.toArray(new String[0]), i -> {
                String key = "rc.map." + codes[button];
                if (values.get(i).isEmpty()) prefs().edit().remove(key).apply();
                else prefs().edit().putString(key, values.get(i)).apply();
                mapping();
            });
        });
    }

    private void keyboard() {
        EditText text = new EditText(a);
        text.setSingleLine(true);
        text.setTextColor(a.getColor(R.color.ink));
        Dialogs.show(Dialogs.prompt(a, "Type on the TV", "Select a text box on the TV first.")
                .setView(text)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.send, (d, w) -> {
                    String value = text.getText().toString();
                    if (value.matches("[\\x20-\\x7E]+")) {
                        s.run("input text '" + value.replace(" ", "%s").replace("'", "'\\''") + "'",
                                out -> {});
                    } else if (!value.isEmpty()) {
                        Toast.makeText(a, "English letters and symbols only", Toast.LENGTH_SHORT).show();
                    }
                }));
    }

    private int dp(int v) { return Ui.dp(a, v); }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        return l;
    }

    private LinearLayout line() {
        LinearLayout l = new LinearLayout(a);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    /** Centers a round button in an equal share of the row. */
    private void add(LinearLayout row, View button, int size) {
        FrameLayout cell = new FrameLayout(a);
        cell.addView(button, new FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER));
        row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private static GradientDrawable surface(float radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF282A3A, 0xFF191A26});
        g.setCornerRadius(radius);
        g.setStroke(2, 0xFF34364A);
        return g;
    }

    private ImageView icon(String kind, int color, Runnable action) {
        ImageView v = new ImageView(a);
        v.setImageDrawable(new Icon(kind, color));
        v.setPadding(dp(14), dp(14), dp(14), dp(14));
        v.setContentDescription(kind);
        v.setOnClickListener(x -> {
            action.run();
        });
        return v;
    }

    private View round(String kind, int color, Runnable action) {
        ImageView v = icon(kind, color, action);
        v.setBackground(surface(dp(40)));
        v.setElevation(dp(4));
        return v;
    }

    private View rocker(String top, String label, String bottom, int up, int down) {
        LinearLayout pill = column();
        pill.setBackground(surface(dp(32)));
        pill.setElevation(dp(4));
        View higher = icon(top, WHITE, () -> key(up));
        higher.setTag(up);
        pill.addView(higher, dp(56), dp(60));
        TextView t = new TextView(a);
        t.setText(label);
        t.setTextSize(12);
        t.setTextColor(0xFF9C9EB8);
        t.setGravity(Gravity.CENTER);
        pill.addView(t, -1, dp(44));
        View lower = icon(bottom, WHITE, () -> key(down));
        lower.setTag(down);
        pill.addView(lower, dp(56), dp(60));
        return pill;
    }

    /** The round direction pad with OK in the middle. */
    private final class Pad extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Pad(Context c) { super(c); }

        private float downX, downY;
        private int held;

        /** Leans the pad so the pressed side sinks, like a physical rocker. */
        private void lean(int code) {
            held = code;
            invalidate();
            if (!on("animation", true)) return;
            setCameraDistance(8000 * getResources().getDisplayMetrics().density);
            float rx = code == 19 ? 16 : code == 20 ? -16 : 0;
            float ry = code == 22 ? 16 : code == 21 ? -16 : 0;
            float scale = code == 23 ? 0.95f : code == 0 ? 1f : 0.98f;
            animate().rotationX(rx).rotationY(ry).scaleX(scale).scaleY(scale)
                    .setDuration(code == 0 ? 160 : 60).start();
        }

        private float radius() { return Math.min(getWidth(), getHeight()) / 2f - dp(12); }

        @Override protected void onDraw(Canvas c) {
            float x = getWidth() / 2f, y = getHeight() / 2f, r = radius();
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF1C1E2C);
            c.drawCircle(x, y, r, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2));
            p.setColor(ACCENT);
            c.drawCircle(x, y, r, p);
            if (swipe) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(WHITE);
                p.setTextSize(dp(15));
                p.setTextAlign(Paint.Align.CENTER);
                c.drawText("Swipe to move, tap for OK", x, y, p);
                return;
            }
            // The side being held is shaded, and the center button slides toward it.
            float ox = held == 22 ? dp(9) : held == 21 ? -dp(9) : 0;
            float oy = held == 20 ? dp(9) : held == 19 ? -dp(9) : 0;
            if (held >= 19 && held <= 22) {
                float start = held == 22 ? -45 : held == 20 ? 45 : held == 21 ? 135 : 225;
                p.setStyle(Paint.Style.FILL);
                p.setColor(0x558B74FF);
                c.drawArc(x - r, y - r, x + r, y + r, start, 90, true, p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x66000000);
            c.drawCircle(x + ox * 0.4f, y + oy * 0.4f + dp(5), r * 0.39f, p);
            p.setColor(held == 23 ? 0xFF343650 : 0xFF2A2C3E);
            c.drawCircle(x + ox, y + oy, r * 0.38f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(ACCENT);
            c.drawCircle(x + ox, y + oy, r * 0.38f, p);
            p.setColor(WHITE);
            p.setStrokeWidth(dp(3));
            p.setStrokeCap(Paint.Cap.ROUND);
            float far = r * 0.74f, w = dp(10), h = dp(6);
            for (int i = 0; i < 4; i++) {
                c.save();
                c.rotate(i * 90, x, y);
                c.drawLine(x - w, y - far + h, x, y - far - h, p);
                c.drawLine(x, y - far - h, x + w, y - far + h, p);
                c.restore();
            }
            p.setStyle(Paint.Style.FILL);
            p.setTextSize(dp(18));
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText("OK", x + ox, y + oy + dp(6), p);
        }

        private int direction(float x, float y) {
            if (Math.hypot(x, y) < radius() * 0.38f) return 23;
            return Math.abs(x) > Math.abs(y) ? (x > 0 ? 22 : 21) : (y > 0 ? 20 : 19);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX() - getWidth() / 2f, y = e.getY() - getHeight() / 2f;
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                downX = x;
                downY = y;
                if (!swipe && Math.hypot(x, y) > radius()) return false;
                buzz(this);
                lean(swipe ? 0 : direction(x, y));
                if (!swipe && direction(x, y) != 23) startRepeat(direction(x, y));
                return true;
            }
            if (e.getAction() == MotionEvent.ACTION_MOVE) return true;
            lean(0);
            stopRepeat();
            if (e.getAction() != MotionEvent.ACTION_UP) return true;
            if (repeated) {
                repeated = false;
            } else if (!swipe) {
                key(direction(downX, downY));
            } else if (Math.hypot(x - downX, y - downY) < dp(24)) {
                key(23);
            } else {
                float dx = x - downX, dy = y - downY;
                key(Math.abs(dx) > Math.abs(dy) ? (dx > 0 ? 22 : 21) : (dy > 0 ? 20 : 19));
            }
            return true;
        }
    }

    /** Line icons on a 24 by 24 grid. */
    private static final class Icon extends Drawable {
        private final String kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Icon(String kind, int color) {
            this.kind = kind;
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }

        private static void poly(Path path, float... xy) {
            path.moveTo(xy[0], xy[1]);
            for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
        }

        @Override public void draw(Canvas c) {
            Path q = new Path();
            switch (kind) {
                case "power": q.addArc(4, 4, 20, 20, -60, 300); poly(q, 12, 2, 12, 11); break;
                case "settings": poly(q, 4, 7, 20, 7); poly(q, 4, 17, 20, 17);
                    q.addCircle(9, 7, 2.5f, Path.Direction.CW); q.addCircle(15, 17, 2.5f, Path.Direction.CW); break;
                case "close": poly(q, 6, 6, 18, 18); poly(q, 18, 6, 6, 18); break;
                case "plus": poly(q, 5, 12, 19, 12); poly(q, 12, 5, 12, 19); break;
                case "minus": poly(q, 5, 12, 19, 12); break;
                case "up": poly(q, 5, 15, 12, 8, 19, 15); break;
                case "down": poly(q, 5, 9, 12, 16, 19, 9); break;
                case "back": poly(q, 9, 5, 4, 10, 9, 15); poly(q, 4, 10, 15, 10, 20, 14, 20, 19); break;
                case "home": poly(q, 3, 11, 12, 3, 21, 11); poly(q, 6, 10, 6, 20, 18, 20, 18, 10); break;
                case "menu": poly(q, 4, 7, 20, 7); poly(q, 4, 12, 20, 12); poly(q, 4, 17, 20, 17); break;
                case "mute": poly(q, 3, 9, 7, 9, 12, 5, 12, 19, 7, 15, 3, 15, 3, 9);
                    poly(q, 16, 9, 22, 15); poly(q, 22, 9, 16, 15); break;
                case "play": poly(q, 4, 5, 13, 12, 4, 19, 4, 5); poly(q, 16, 5, 16, 19);
                    poly(q, 21, 5, 21, 19); break;
                case "rewind": poly(q, 11, 6, 3, 12, 11, 18, 11, 6); poly(q, 21, 6, 13, 12, 21, 18, 21, 6); break;
                case "forward": poly(q, 3, 6, 11, 12, 3, 18, 3, 6); poly(q, 13, 6, 21, 12, 13, 18, 13, 6); break;
                case "keyboard": q.addRect(2, 6, 22, 18, Path.Direction.CW); poly(q, 7, 15, 17, 15);
                    for (int x = 6; x <= 18; x += 4) poly(q, x, 10, x + 0.1f, 10); break;
                case "source": poly(q, 10, 5, 21, 5, 21, 19, 10, 19); poly(q, 2, 12, 14, 12);
                    poly(q, 10, 8, 14, 12, 10, 16); break;
                default:
                    for (int x = 5; x <= 19; x += 7) {
                        for (int y = 5; y <= 19; y += 7) q.addCircle(x, y, 1, Path.Direction.CW);
                    }
            }
            c.save();
            c.translate(getBounds().left, getBounds().top);
            c.scale(getBounds().width() / 24f, getBounds().height() / 24f);
            c.drawPath(q, p);
            c.restore();
        }

        @Override public int getIntrinsicWidth() { return 72; }
        @Override public int getIntrinsicHeight() { return 72; }
        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
