package dev.droptv;

import android.app.Activity;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Favorite apps, files, sleep timer and cleanup on the connected TV. */
final class TvTools {
    private final Activity a;
    private final TransferService s;

    private TvTools(Activity a, TransferService s) {
        this.a = a;
        this.s = s;
    }

    static void show(Activity a, TransferService s) {
        if (s == null) return;
        TvTools t = new TvTools(a, s);
        String[] items = {"Favorite apps", "Files and Play on TV", "Sleep timer", "Cleaner"};
        t.pick("TV tools", items, i -> {
            if (i == 0) t.favorites();
            else if (i == 1) FileManager.show(a, s);
            else if (i == 2) t.sleep();
            else t.cleaner();
        });
    }

    private interface Choice { void at(int index); }

    private void pick(String title, String[] items, Choice choice) {
        Dialogs.show(Dialogs.prompt(a, title, null).setItems(items, (d, i) -> choice.at(i))
                .setNegativeButton("Close", null));
    }

    private void tell(String title, String message) {
        if (!a.isFinishing()) Dialogs.notice(a, title, message);
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private Set<String> saved() {
        Set<String> set = new LinkedHashSet<>();
        for (String id : a.getSharedPreferences("tv", 0).getString("favorites", "").split(",")) {
            if (!id.isEmpty()) set.add(id);
        }
        return set;
    }

    private void favorites() {
        List<String> list = new ArrayList<>(saved());
        List<String> items = new ArrayList<>(list);
        items.add("+ Add or remove apps");
        pick("Favorite apps", items.toArray(new String[0]), i -> {
            if (i == list.size()) {
                edit();
                return;
            }
            String start = "monkey -p " + list.get(i) + " -c android.intent.category.";
            s.run(start + "LEANBACK_LAUNCHER 1 || " + start + "LAUNCHER 1", out -> {
                if (!out.contains("Events injected: 1")) tell("Favorites", "Could not open that app.");
            });
        });
    }

    private void edit() {
        s.run("pm list packages -3", out -> {
            List<String> apps = new ArrayList<>();
            for (String line : out.split("\\r?\\n")) {
                String id = line.replace("package:", "").trim();
                if (line.startsWith("package:") && id.matches("[A-Za-z0-9_.]+")) apps.add(id);
            }
            java.util.Collections.sort(apps);
            Set<String> chosen = saved();
            boolean[] on = new boolean[apps.size()];
            for (int i = 0; i < on.length; i++) on[i] = chosen.contains(apps.get(i));
            Dialogs.show(Dialogs.prompt(a, "Choose favorites", null)
                    .setMultiChoiceItems(apps.toArray(new String[0]), on, (d, i, checked) -> {
                        if (checked) chosen.add(apps.get(i));
                        else chosen.remove(apps.get(i));
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton("Save", (d, w) -> a.getSharedPreferences("tv", 0).edit()
                            .putString("favorites", String.join(",", chosen)).apply()));
        });
    }

    private void sleep() {
        SharedPreferences prefs = a.getSharedPreferences("tv", 0);
        String key = "sleep:" + s.address;
        int[] minutes = {15, 30, 60, 90};
        String[] items = {"15 minutes", "30 minutes", "60 minutes", "90 minutes", "Cancel timer"};
        pick("Turn the screen off in", items, i -> {
            String old = prefs.getString(key, "");
            String stop = old.matches("\\d+") ? "kill " + old + " 2>/dev/null; " : "";
            if (i == 4) {
                s.run(stop + "echo ok", out -> {
                    prefs.edit().remove(key).apply();
                    tell("Sleep timer", "Cancelled.");
                });
                return;
            }
            s.run(stop + "nohup sh -c 'sleep " + minutes[i] * 60
                    + "; input keyevent 223' >/dev/null 2>&1 & echo $!", out -> {
                boolean ok = out.trim().matches("\\d+");
                if (ok) prefs.edit().putString(key, out.trim()).apply();
                tell("Sleep timer", ok ? "Set for " + items[i] + "." : out.trim());
            });
        });
    }

    private void cleaner() {
        String[] items = {"Show storage and memory", "Clear app caches", "Close background apps"};
        pick("Cleaner", items, i -> {
            String command = i == 0
                    ? "df -h /data; grep -E 'MemTotal|MemAvailable' /proc/meminfo"
                    : i == 1 ? "pm trim-caches 999999999999" : "am kill-all";
            s.run(command, out -> tell(items[i], out.trim().isEmpty() ? "Done." : out.trim()));
        });
    }
}
