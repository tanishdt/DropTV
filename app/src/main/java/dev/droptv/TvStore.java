package dev.droptv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.ArrayAdapter;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Remembers TVs that connected, and scans the Wi-Fi for open ADB ports. */
final class TvStore {
    private static final class Tv {
        final String ip, name;
        final int port;

        Tv(String ip, int port, String name) {
            this.ip = ip;
            this.port = port;
            this.name = name;
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("tv", Context.MODE_PRIVATE);
    }

    private static List<Tv> load(Context c) {
        List<Tv> list = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("history", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                list.add(new Tv(o.getString("ip"), o.getInt("port"), o.getString("name")));
            }
        } catch (JSONException ignored) {
            // Unreadable history is treated as empty.
        }
        return list;
    }

    private static void store(Context c, List<Tv> list) {
        JSONArray a = new JSONArray();
        try {
            for (Tv tv : list) {
                a.put(new JSONObject().put("ip", tv.ip).put("port", tv.port).put("name", tv.name));
            }
        } catch (JSONException e) {
            return;
        }
        prefs(c).edit().putString("history", a.toString()).apply();
    }

    /** Newest first, at most 10. */
    static synchronized void save(Context c, String ip, int port, String name) {
        List<Tv> list = load(c);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).ip.equals(ip)) list.remove(i);
        }
        list.add(0, new Tv(ip, port, name));
        while (list.size() > 10) list.remove(list.size() - 1);
        store(c, list);
    }

    /** The user's name for a TV. The model name stays stored for verifying the target. */
    static String label(Context c, String endpoint, String model) {
        String alias = prefs(c).getString("alias:" + endpoint, "");
        return alias.isEmpty() ? model : alias;
    }

    /** Each entry is {name, "ip:port"}. */
    static List<String[]> targets(Context c) {
        List<String[]> out = new ArrayList<>();
        for (Tv tv : load(c)) out.add(new String[]{tv.name, tv.ip + ":" + tv.port});
        return out;
    }

    static AlertDialog pick(Activity screen, BiConsumer<String, Integer> choose) {
        List<Tv> saved = load(screen);
        List<Tv> rows = new ArrayList<>(saved);
        AlertDialog.Builder b = Dialogs.prompt(screen, "My TVs", "Scanning your Wi-Fi…");
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(b.getContext(),
                android.R.layout.simple_list_item_1, new ArrayList<String>()) {
            @Override public android.view.View getView(int i, android.view.View old,
                    android.view.ViewGroup parent) {
                String[] s = getItem(i).split("\n", 2);
                return Ui.row(getContext(), getContext().getDrawable(R.drawable.ic_tv), s[0],
                        s.length > 1 ? s[1] : "", false, false);
            }
        };
        for (Tv tv : saved) adapter.add(label(screen, tv.ip + ":" + tv.port, tv.name) + "\nSaved • " + tv.ip + ":" + tv.port);
        b.setAdapter(adapter, (d, which) -> {
            Tv tv = rows.get(which);
            if (!tv.ip.isEmpty()) choose.accept(tv.ip, tv.port);
        })
                .setNegativeButton("Close", null);
        if (!saved.isEmpty()) {
            b.setNeutralButton("Clear saved", (d, w) -> store(screen, new ArrayList<Tv>()));
        }
        AlertDialog dialog = Dialogs.show(b);
        scan(screen, dialog, rows, adapter);
        return dialog;
    }

    private static String localAddress() {
        String fallback = null;
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp()) continue;
                for (InetAddress address : Collections.list(n.getInetAddresses())) {
                    if (!(address instanceof Inet4Address) || !address.isSiteLocalAddress()) continue;
                    if (n.getName().startsWith("wlan")) return address.getHostAddress();
                    fallback = address.getHostAddress();
                }
            }
        } catch (IOException ignored) {
            // No network: nothing to scan.
        }
        return fallback;
    }

    private static void scan(Activity screen, AlertDialog dialog, List<Tv> rows,
            ArrayAdapter<String> adapter) {
        String own = localAddress();
        if (own == null) {
            adapter.add("No Wi-Fi network found");
            rows.add(new Tv("", 5555, ""));
            return;
        }
        String base = own.substring(0, own.lastIndexOf('.') + 1);
        ExecutorService pool = Executors.newFixedThreadPool(48);
        AtomicInteger left = new AtomicInteger(254);
        for (int i = 1; i <= 254; i++) {
            String ip = base + i;
            pool.execute(() -> {
                boolean open = false;
                if (dialog.isShowing() && !ip.equals(own)) {
                    try (Socket socket = new Socket()) {
                        socket.connect(new InetSocketAddress(ip, 5555), 600);
                        open = true;
                    } catch (IOException ignored) {
                        // Nothing listening here.
                    }
                }
                boolean found = open;
                boolean last = left.decrementAndGet() == 0;
                screen.runOnUiThread(() -> {
                    if (!dialog.isShowing()) return;
                    if (found && !contains(rows, ip)) {
                        rows.add(new Tv(ip, 5555, ""));
                        adapter.add("Found on Wi-Fi\n" + ip + ":5555");
                    }
                    if (last) {
                        android.widget.TextView hint = dialog.findViewById(R.id.dialog_hint);
                        if (hint != null) {
                            hint.setText(rows.isEmpty()
                                    ? "No TVs found. Check that network debugging is on."
                                    : "Tap a TV to connect");
                        }
                    }
                });
            });
        }
        pool.shutdown();
    }

    private static boolean contains(List<Tv> rows, String ip) {
        for (Tv tv : rows) if (tv.ip.equals(ip)) return true;
        return false;
    }
}
