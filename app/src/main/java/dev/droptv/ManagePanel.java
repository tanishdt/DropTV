package dev.droptv;

import android.app.Activity;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Saved TVs, then the apps installed on the connected one. */
final class ManagePanel {
    interface Host {
        TransferService service();
        void connectTo(String endpoint);
    }

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.]+");

    private final Activity screen;
    private final Host host;
    private final TextView title;
    private final ArrayAdapter<String> adapter;
    private final List<Runnable> actions = new ArrayList<>();
    private String state = "";
    private boolean apps;
    private final LinearLayout quick;
    private final TextView subtitle;

    ManagePanel(Activity screen, LinearLayout box, Host host) {
        this.screen = screen;
        this.host = host;
        title = new TextView(screen);
        title.setTextSize(22);
        title.setTextColor(screen.getColor(R.color.ink));
        int pad = Ui.dp(screen, 20);
        title.setPadding(pad, pad, pad, pad / 2);
        ListView list = new ListView(screen);
        adapter = new ArrayAdapter<String>(screen, android.R.layout.simple_list_item_1) {
            @Override public android.view.View getView(int i, android.view.View old,
                    android.view.ViewGroup parent) {
                return card(getItem(i));
            }
        };
        quick = new LinearLayout(screen);
        quick.setOrientation(LinearLayout.VERTICAL);
        list.addFooterView(quick, null, false);
        list.setDividerHeight(0);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setPadding(Ui.dp(screen, 16), 0, Ui.dp(screen, 16), Ui.dp(screen, 16));
        list.setClipToPadding(false);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> actions.get(i).run());
        list.setOnItemLongClickListener((p, v, i, id) -> {
            List<String[]> tvs = TvStore.targets(screen);
            if (apps || i >= tvs.size()) return false;
            String key = "alias:" + tvs.get(i)[1];
            android.widget.EditText input = new android.widget.EditText(screen);
            input.setSingleLine(true);
            input.setTextColor(screen.getColor(R.color.ink));
            input.setText(TvStore.label(screen, tvs.get(i)[1], tvs.get(i)[0]));
            Dialogs.show(Dialogs.prompt(screen, "Rename TV", null).setView(input)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton("Save", (d, w) -> {
                        screen.getSharedPreferences("tv", 0).edit()
                                .putString(key, input.getText().toString().trim()).apply();
                        showTvs();
                    }));
            return true;
        });
        title.setTextSize(28);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        subtitle = new TextView(screen);
        subtitle.setTextColor(screen.getColor(R.color.muted));
        subtitle.setPadding(pad, 0, pad, pad / 2);
        box.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x338B74FF, 0x00000000, 0x00000000}));
        box.addView(title);
        box.addView(subtitle);
        box.addView(list, -1, -1);
    }

    void refresh(boolean force) {
        TransferService s = host.service();
        String now = s == null ? "" : s.address + s.connected() + s.busy();
        if (!force && now.equals(state)) return;
        state = now;
        if (apps && s != null && s.connected()) return;
        showTvs();
    }

    private void row(String text, Runnable action) {
        actions.add(action);
        adapter.add(text);
    }

    private void clear(String heading) {
        title.setText(heading);
        actions.clear();
        adapter.clear();
        quick.removeAllViews();
        subtitle.setText(apps ? "‹  Back to TVs" : "Tap to connect  •  Hold to rename");
        subtitle.setOnClickListener(apps ? v -> showTvs() : null);
        subtitle.setClickable(apps);
    }

    private void showTvs() {
        apps = false;
        clear("Your TVs");
        TransferService s = host.service();
        for (String[] tv : TvStore.targets(screen)) {
            boolean on = s != null && s.connected() && tv[1].equals(s.address);
            row(TvStore.label(screen, tv[1], tv[0]) + "\n" + tv[1] + (on ? "  •  Connected" : "  •  Tap to connect"), () -> {
                if (on) showApps();
                else host.connectTo(tv[1]);
            });
        }
        if (actions.isEmpty()) row("No saved TVs yet\nConnect one from the Home tab", () -> {});
    }

    /** One TV or app as a rounded card with an icon, two lines and an arrow. */
    private android.view.View card(String item) {
        String[] lines = item.split("\n", 2);
        boolean on = item.endsWith("Connected");
        LinearLayout row = new LinearLayout(screen);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.card);
        int pad = Ui.dp(screen, apps ? 12 : 18);
        row.setPadding(pad, pad, pad, pad);
        ImageView icon = new ImageView(screen);
        icon.setImageResource(apps ? R.drawable.ic_fm_apk : R.drawable.ic_tv);
        icon.setColorFilter(screen.getColor(R.color.accent));
        icon.setBackground(circle(0x2E8B74FF));
        int inner = Ui.dp(screen, apps ? 9 : 14);
        icon.setPadding(inner, inner, inner, inner);
        row.addView(icon, Ui.dp(screen, apps ? 42 : 60), Ui.dp(screen, apps ? 42 : 60));
        LinearLayout words = new LinearLayout(screen);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(pad, 0, pad / 2, 0);
        words.addView(label(lines[0], apps ? 14 : 17, screen.getColor(R.color.ink)));
        if (lines.length > 1) {
            words.addView(label((on ? "●  " : "") + lines[1], 12,
                    on ? 0xFF6FE0C2 : screen.getColor(R.color.muted)));
        }
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView next = new ImageView(screen);
        next.setImageResource(R.drawable.ic_fm_next);
        next.setColorFilter(screen.getColor(R.color.muted));
        int size = 18;
        if (on && !apps) {
            // The connected TV gets a three-dot menu in place of the arrow.
            next.setImageResource(R.drawable.ic_fm_more);
            next.setContentDescription("More actions");
            int edge = Ui.dp(screen, 10);
            next.setPadding(edge, edge, edge, edge);
            next.setOnClickListener(this::menu);
            size = 44;
        }
        row.addView(next, Ui.dp(screen, size), Ui.dp(screen, size));
        LinearLayout space = new LinearLayout(screen);
        space.setPadding(0, Ui.dp(screen, 5), 0, Ui.dp(screen, 5));
        space.addView(row, -1, -2);
        return space;
    }

    private TextView label(String value, int size, int color) {
        TextView v = new TextView(screen);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setPadding(0, Ui.dp(screen, 2), 0, Ui.dp(screen, 2));
        return v;
    }

    private static android.graphics.drawable.GradientDrawable circle(int color) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    private void menu(android.view.View anchor) {
        android.widget.PopupMenu menu = new android.widget.PopupMenu(screen, anchor);
        String[] names = {"Remote", "Apps Manager", "Files", "Tools", "Screenshot"};
        for (int i = 0; i < names.length; i++) menu.getMenu().add(0, i, i, names[i]);
        menu.setOnMenuItemClickListener(item -> {
            int i = item.getItemId();
            if (i == 0) Remote.show(screen, host.service());
            else if (i == 1) showApps();
            else if (i == 2) FileManager.show(screen, host.service());
            else if (i == 3) TvTools.show(screen, host.service());
            else Extras.save(screen, host.service(), "screencap -p",
                    "tv-" + System.currentTimeMillis() + ".png", "image/png");
            return true;
        });
        menu.show();
    }

    private void shell(String command, Consumer<String> done) {
        TransferService s = host.service();
        if (s != null) s.run(command, done);
    }

    private void showApps() {
        apps = true;
        clear("Loading apps…");
        shell("pm list packages -3", out -> {
            if (!apps) return;
            clear("Apps Manager");
            List<String> names = new ArrayList<>();
            for (String line : out.split("\\r?\\n")) {
                if (line.startsWith("package:")) names.add(line.substring(8).trim());
            }
            java.util.Collections.sort(names);
            for (String name : names) {
                if (NAME.matcher(name).matches()) row(name, () -> options(name));
            }
            if (names.isEmpty()) row(out.trim().isEmpty() ? "No installed apps." : out.trim(), () -> {});
        });
    }

    private void options(String app) {
        String[] items = {"Open on TV", "Grant permissions", "Accessibility on / off", "Force stop", "Clear data", "Copy APK to phone", "Uninstall"};
        Dialogs.show(Dialogs.prompt(screen, app, null).setItems(items, (d, i) -> {
            if (i == 0) open(app);
            else if (i == 1) grant(app);
            else if (i == 2) accessibility(app);
            else if (i == 3) shell("am force-stop " + app,
                    out -> Dialogs.notice(screen, "Force stop", out.trim().isEmpty() ? "Stopped." : out.trim()));
            else if (i == 4) Dialogs.show(Dialogs.prompt(screen, "Clear data?", app)
                    .setMessage("This erases the app’s logins and settings on the TV.")
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton("Clear", (x, y) -> shell("pm clear " + app,
                            out -> Dialogs.notice(screen, "Clear data", out.trim()))));
            else if (i == 5) copy(app);
            else Dialogs.show(Dialogs.prompt(screen, "Uninstall?", app)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton("Uninstall", (x, y) -> shell("pm uninstall " + app, out -> {
                        Dialogs.notice(screen, "Uninstall", out.trim());
                        if (apps) showApps();
                    })));
        }).setNegativeButton(R.string.cancel, null));
    }

    private void copy(String app) {
        shell("pm path " + app, out -> {
            for (String line : out.split("\\r?\\n")) {
                if (!line.startsWith("package:")) continue;
                String path = line.substring(8).trim();
                if (path.contains("'")) continue;
                Extras.save(screen, host.service(), "cat '" + path + "'",
                        app + "-" + path.substring(path.lastIndexOf('/') + 1),
                        "application/vnd.android.package-archive");
            }
        });
    }

    private void grant(String app) {
        shell("dumpsys package " + app, out -> {
            Matcher m = Pattern.compile("(android\\.permission\\.[A-Z0-9_]+): granted=false").matcher(out);
            StringBuilder command = new StringBuilder();
            while (m.find()) command.append("pm grant " + app + " " + m.group(1) + "; ");
            if (command.length() == 0) {
                Dialogs.notice(screen, "Permissions", "No runtime permissions waiting to be granted.");
                return;
            }
            shell(command.toString(), result -> Dialogs.notice(screen, "Permissions",
                    result.trim().isEmpty() ? "Granted." : result.trim()));
        });
    }

    private void open(String app) {
        // TV apps usually declare the Leanback launcher; phone-style apps only the normal one.
        String start = "monkey -p " + app + " -c android.intent.category.";
        shell(start + "LEANBACK_LAUNCHER 1 || " + start + "LAUNCHER 1", out -> {
            if (!out.contains("Events injected: 1")) {
                Dialogs.notice(screen, "Open on TV", "The TV could not open this app.");
            }
        });
    }

    private static final String ENABLED = "settings get secure enabled_accessibility_services";

    private void accessibility(String app) {
        shell("cmd package query-services --brief -a android.accessibilityservice.AccessibilityService",
                out -> {
            Matcher m = Pattern.compile("(?m)^\\s*(" + Pattern.quote(app) + "/[A-Za-z0-9_.$]+)\\s*$")
                    .matcher(out);
            if (!m.find()) {
                Dialogs.notice(screen, "Accessibility", "No accessibility service found for this app.");
                return;
            }
            String service = m.group(1);
            shell(ENABLED, current -> {
                String old = current.trim().equals("null") ? "" : current.trim();
                if (!old.matches("[A-Za-z0-9_.$/:]*")) {
                    Dialogs.notice(screen, "Accessibility", old);
                    return;
                }
                boolean on = enabled(old, app);
                Dialogs.show(Dialogs.prompt(screen, "Accessibility", app)
                        .setMessage(on ? "Currently on." : "Currently off.")
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(on ? "Turn off" : "Turn on",
                                (d, w) -> setAccessibility(app, service, old, !on)));
            });
        });
    }

    private static boolean enabled(String list, String app) {
        for (String entry : list.split(":")) {
            if (entry.startsWith(app + "/")) return true;
        }
        return false;
    }

    private void setAccessibility(String app, String service, String old, boolean on) {
        StringBuilder value = new StringBuilder();
        for (String entry : old.split(":")) {
            if (!entry.isEmpty() && !entry.startsWith(app + "/")) value.append(entry).append(':');
        }
        if (on) value.append(service).append(':');
        String command;
        if (value.length() == 0) {
            command = "settings delete secure enabled_accessibility_services";
        } else {
            value.setLength(value.length() - 1);
            command = "settings put secure enabled_accessibility_services '" + value + "'";
        }
        if (on) command += " && settings put secure accessibility_enabled 1";
        // Read the setting back, so the message reports what the TV actually stored.
        shell(command, result -> shell(ENABLED, now -> Dialogs.notice(screen, "Accessibility",
                enabled(now.trim(), app) == on ? (on ? "Turned on." : "Turned off.")
                        : "The TV did not accept the change. " + result.trim())));
    }
}
