package dev.droptv;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.SharedPreferences;
import android.graphics.*;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.*;
import android.webkit.MimeTypeMap;
import android.widget.*;
import java.io.ByteArrayOutputStream;
import java.util.*;

/** Full-screen browser for the TV's shared storage. Hold an item to select several. */
final class FileManager {
    private static final String ROOT = "/sdcard";

    private static final class Item {
        String name, path;
        boolean dir;
        long size, time;
    }

    private final Activity a;
    private final TransferService s;
    private final SharedPreferences prefs;
    private final Dialog dialog;
    private final List<Item> items = new ArrayList<>();
    private final Set<String> picked = new LinkedHashSet<>();
    private final List<String> clip = new ArrayList<>();
    private final Map<String, Bitmap> thumbs = new HashMap<>();
    private final TextView title, status;
    private final GridView grid;
    private final LinearLayout bar;
    private static final String TRASH = ROOT + "/.droptv-trash";
    private static final String STAT = " -exec stat -c '%F/%s/%Y/%n' {} + 2>/dev/null";
    private final Map<String, Integer> counts = new HashMap<>();
    private LinearLayout home, crumbs, tools;
    private String folder = ROOT, query;
    private String heading = "";
    private boolean atHome = true;
    private LinearLayout header, select;
    private boolean moving, loading;

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View old, ViewGroup parent) {
            Item f = items.get(i);
            String path = f.path;
            Bitmap thumb = thumbs.get(path);
            if (thumb == null && !f.dir) thumbnail(path, f);
            Drawable icon = thumb != null ? new BitmapDrawable(a.getResources(), thumb) : icon(f);
            String sub = f.dir ? counts.containsKey(f.name) ? counts.get(f.name) + " items" : "Folder" : android.text.format.Formatter.formatShortFileSize(a, f.size);
            sub += "  •  " + new java.text.SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(new Date(f.time * 1000));
            LinearLayout row = Ui.row(a, icon, f.name, sub, grid.getNumColumns() > 1, picked.contains(path));
            if (picked.isEmpty() || grid.getNumColumns() > 1) return row;
            TextView check = text(picked.contains(path) ? "●" : "○", 22,
                    a.getColor(picked.contains(path) ? R.color.accent : R.color.muted));
            row.addView(check, 0);
            return row;
        }
    };

    static void show(Activity a, TransferService s) {
        if (s != null) new FileManager(a, s);
    }

    private FileManager(Activity a, TransferService s) {
        this.a = a;
        this.s = s;
        prefs = a.getSharedPreferences("tv", 0);
        dialog = new Dialog(a, android.R.style.Theme_Material_NoActionBar);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0E0F16);
        root.setFitsSystemWindows(true);
        header = new LinearLayout(a);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(iconButton(R.drawable.ic_fm_back, this::back), Ui.dp(a, 52), Ui.dp(a, 52));
        title = new TextView(a);
        title.setTextSize(18);
        title.setTextColor(a.getColor(R.color.ink));
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.START);
        title.setPadding(Ui.dp(a, 12), 0, Ui.dp(a, 12), 0);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(iconButton(R.drawable.ic_fm_search, () -> ask("Search files", "", this::search)),
                Ui.dp(a, 52), Ui.dp(a, 52));
        header.addView(iconButton(R.drawable.ic_fm_more, this::settings), Ui.dp(a, 52), Ui.dp(a, 52));
        status = new TextView(a);
        status.setTextColor(a.getColor(R.color.muted));
        status.setGravity(Gravity.CENTER);
        grid = new GridView(a);
        grid.setAdapter(adapter);
        bar = new LinearLayout(a);
        root.addView(header);
        select = new LinearLayout(a);
        select.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(select);
        crumbs = new LinearLayout(a);
        HorizontalScrollView trail = new HorizontalScrollView(a);
        trail.addView(crumbs);
        root.addView(trail);
        tools = new LinearLayout(a);
        root.addView(tools);
        home = new LinearLayout(a);
        home.setOrientation(LinearLayout.VERTICAL);
        ScrollView page = new ScrollView(a);
        page.addView(home);
        root.addView(page, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(status);
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(bar);
        grid.setOnItemClickListener((p, v, i, id) -> {
            Item f = items.get(i);
            if (!picked.isEmpty()) toggle(f);
            else if (f.dir) open(f.path);
            else play(f);
        });
        grid.setOnItemLongClickListener((p, v, i, id) -> {
            toggle(items.get(i));
            return true;
        });
        dialog.setOnKeyListener((d, code, e) -> {
            if (code != KeyEvent.KEYCODE_BACK) return false;
            if (e.getAction() == KeyEvent.ACTION_UP) back();
            return true;
        });
        dialog.setContentView(root);
        dialog.show();
        dialog.getWindow().setLayout(-1, -1);
        home();
    }

    private Button button(String label, Runnable action) {
        Button b = new Button(a);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTextColor(a.getColor(R.color.accent));
        b.setBackgroundColor(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(0, 0, 0, 0);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void back() {
        if (!picked.isEmpty()) {
            picked.clear();
            refresh();
        } else if (atHome) {
            dialog.dismiss();
        } else if (query == null && !folder.equals(ROOT)) {
            open(folder.substring(0, folder.lastIndexOf('/')));
        } else {
            home();
        }
    }

    private void reload() {
        if (atHome) home();
        else if (query != null) results(heading, query);
        else open(folder);
    }

    private TextView text(String value, int size, int color) {
        TextView v = new TextView(a);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setPadding(Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4));
        return v;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundResource(R.drawable.card);
        c.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(Ui.dp(a, 14), Ui.dp(a, 6), Ui.dp(a, 14), Ui.dp(a, 6));
        home.addView(c, p);
        return c;
    }

    private void home() {
        atHome = true;
        query = null;
        folder = ROOT;
        picked.clear();
        title.setText("TV Files");
        status.setText("");
        home.removeAllViews();
        refresh();

        LinearLayout storage = card();
        storage.setOrientation(LinearLayout.HORIZONTAL);
        storage.setGravity(Gravity.CENTER_VERTICAL);
        float[] share = {0};
        View ring = new View(a) {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c) {
                float w = getWidth(), edge = Ui.dp(a, 8);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(edge);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setColor(0xFF34364A);
                c.drawArc(edge, edge, w - edge, w - edge, 0, 360, false, p);
                p.setColor(0xFF8B74FF);
                c.drawArc(edge, edge, w - edge, w - edge, -90, share[0] * 360, false, p);
                p.setStyle(Paint.Style.FILL);
                p.setColor(a.getColor(R.color.ink));
                p.setTextSize(Ui.dp(a, 18));
                p.setTextAlign(Paint.Align.CENTER);
                c.drawText(Math.round(share[0] * 100) + "%", w / 2, w / 2 + Ui.dp(a, 6), p);
            }
        };
        storage.addView(ring, Ui.dp(a, 92), Ui.dp(a, 92));
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        words.setPadding(Ui.dp(a, 16), 0, 0, 0);
        words.addView(text("TV storage", 18, a.getColor(R.color.ink)));
        TextView used = text("Checking space…", 13, a.getColor(R.color.muted));
        words.addView(used);
        words.addView(text("Browse all files", 13, a.getColor(R.color.accent)));
        storage.addView(words);
        storage.setOnClickListener(v -> open(ROOT));
        s.run("df " + ROOT + " | tail -n 1", out -> {
            String[] p = out.trim().split("\\s+");
            if (p.length < 4 || !p[1].matches("\\d+") || !p[2].matches("\\d+")) {
                used.setText("Space unknown");
                return;
            }
            long total = Long.parseLong(p[1]) * 1024, taken = Long.parseLong(p[2]) * 1024;
            used.setText(android.text.format.Formatter.formatShortFileSize(a, taken) + " used of "
                    + android.text.format.Formatter.formatShortFileSize(a, total));
            share[0] = taken / (float) Math.max(1, total);
            ring.invalidate();
        });

        String[] names = {"Images", "Videos", "Audio", "Documents", "Downloads", "APK files"};
        String[] types = {"jpg jpeg png gif webp", "mp4 mkv avi webm mov ts", "mp3 m4a wav flac ogg aac",
                "pdf txt doc docx xls xlsx ppt pptx", "", "apk apkm"};
        int[] icons = {R.drawable.ic_fm_image, R.drawable.ic_fm_video, R.drawable.ic_fm_audio,
                R.drawable.ic_fm_doc, R.drawable.ic_fm_download, R.drawable.ic_fm_apk};
        int[] colors = {0xFF2E9E86, 0xFFD0566A, 0xFFC9822F, 0xFF4F7FD9, 0xFF7B63F2, 0xFF4C9A45};
        home.addView(text("    Library", 15, a.getColor(R.color.muted)));
        LinearLayout pair = null;
        for (int i = 0; i < names.length; i++) {
            int index = i;
            if (i % 2 == 0) {
                pair = new LinearLayout(a);
                pair.setPadding(Ui.dp(a, 10), 0, Ui.dp(a, 10), 0);
                home.addView(pair);
            }
            LinearLayout tile = new LinearLayout(a);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setPadding(Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 14));
            android.graphics.drawable.GradientDrawable back = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    new int[]{colors[i], (colors[i] & 0x00FFFFFF) | 0x66000000});
            back.setCornerRadius(Ui.dp(a, 18));
            tile.setBackground(back);
            ImageView image = new ImageView(a);
            image.setImageDrawable(tint(icons[i], Color.WHITE));
            tile.addView(image, Ui.dp(a, 32), Ui.dp(a, 32));
            tile.addView(text(names[i], 15, Color.WHITE));
            tile.setOnClickListener(v -> {
                if (index == 4) {
                    open(ROOT + "/Download");
                    return;
                }
                StringBuilder match = new StringBuilder();
                for (String ext : types[index].split(" ")) {
                    match.append(match.length() == 0 ? "" : " -o ").append("-iname '*." + ext + "'");
                }
                results(names[index], "find " + ROOT + " -type f ! -path '*/.*' \\( " + match + " \\)" + STAT);
            });
            LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(0, -2, 1);
            place.setMargins(Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4), Ui.dp(a, 4));
            pair.addView(tile, place);
        }

        home.addView(text("    Shortcuts", 15, a.getColor(R.color.muted)));
        link(R.drawable.ic_fm_star, 0xFFE4B43C, "Favorites", () -> {
            StringBuilder all = new StringBuilder();
            for (String path : stars()) all.append(' ').append(quote(path));
            results("Favorites", all.length() == 0 ? "true"
                    : "stat -c '%F/%s/%Y/%n' --" + all + " 2>/dev/null");
        });
        link(R.drawable.ic_fm_clock, 0xFF4F7FD9, "Recent files", () -> results("Last 7 days",
                "find " + ROOT + " -type f -mtime -7 ! -path '*/.*' ! -path '*/Android/*'" + STAT));
        link(R.drawable.ic_fm_trash, 0xFFD0566A, "Trash", () -> results("Trash",
                "find " + TRASH + " -mindepth 2 -maxdepth 2" + STAT));
        link(R.drawable.ic_fm_chart, 0xFF2E9E86, "Large files", () -> results("Files over 50 MB",
                "find " + ROOT + " -type f -size +50000k" + STAT));
    }

    private Drawable tint(int res, int color) {
        Drawable d = a.getDrawable(res).mutate();
        d.setTint(color);
        return d;
    }

    private ImageView iconButton(int res, Runnable run) {
        ImageView v = new ImageView(a);
        v.setImageDrawable(tint(res, a.getColor(R.color.ink)));
        v.setPadding(Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 14));
        v.setOnClickListener(x -> run.run());
        return v;
    }

    private void link(int res, int color, String label, Runnable run) {
        LinearLayout row = card();
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView image = new ImageView(a);
        image.setImageDrawable(tint(res, color));
        row.addView(image, Ui.dp(a, 26), Ui.dp(a, 26));
        TextView name = text(label, 16, a.getColor(R.color.ink));
        name.setPadding(Ui.dp(a, 14), 0, 0, 0);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView next = new ImageView(a);
        next.setImageDrawable(tint(R.drawable.ic_fm_next, a.getColor(R.color.muted)));
        row.addView(next, Ui.dp(a, 18), Ui.dp(a, 18));
        row.setOnClickListener(v -> run.run());
    }

    private void search(String words) {
        String safe = words.replaceAll("[*?\\[\\]\\\\]", "");
        results("Search: " + words, "find " + ROOT + " -iname " + quote("*" + safe + "*") + STAT);
    }

    private static String quote(String v) {
        return "'" + v.replace("'", "'\\''") + "'";
    }

    private void open(String path) {
        folder = path;
        query = null;
        load(path, "cd " + quote(path) + " && stat -c '%F/%s/%Y/%n' -- * .*; "
                + "for d in */ .*/; do echo \"C/$(ls -A \"$d\" 2>/dev/null | wc -l)/0/${d%/}\"; done");
    }

    private void results(String name, String command) {
        heading = name;
        query = command;
        load(name, command);
    }

    private void load(String name, String command) {
        atHome = false;
        picked.clear();
        items.clear();
        counts.clear();
        title.setText(query == null ? "Files" : name);
        status.setText("Loading…");
        refresh();
        String wanted = query == null ? folder : query;
        s.run(command, out -> {
            if (atHome || !wanted.equals(query == null ? folder : query)) return;
            items.clear();
            boolean hidden = prefs.getBoolean("fm.hidden", false) || heading.equals("Trash") && query != null;
            for (String line : out.split("\\r?\\n")) {
                String[] p = line.split("/", 4);
                if (p.length < 4 || !p[1].trim().matches("\\d+")) continue;
                if (p[0].equals("C")) {
                    counts.put(p[3], Integer.parseInt(p[1].trim()));
                    continue;
                }
                if (!p[2].matches("\\d+")) continue;
                Item f = new Item();
                f.path = query == null ? folder + "/" + p[3] : p[3];
                f.name = f.path.substring(f.path.lastIndexOf('/') + 1);
                if (f.name.equals(".") || f.name.equals("..")) continue;
                if (!hidden && f.name.startsWith(".")) continue;
                f.dir = p[0].equals("directory");
                f.size = Long.parseLong(p[1]);
                f.time = Long.parseLong(p[2]);
                items.add(f);
            }
            int sort = prefs.getInt("fm.sort", 0);
            int way = prefs.getBoolean("fm.reverse", false) ? -1 : 1;
            Collections.sort(items, (x, y) -> {
                if (x.dir != y.dir) return x.dir ? -1 : 1;
                if (sort == 1) return way * Long.compare(y.time, x.time);
                if (sort == 2) return way * Long.compare(y.size, x.size);
                return way * x.name.compareToIgnoreCase(y.name);
            });
            status.setText(items.isEmpty() ? "Nothing here" : "");
            refresh();
        });
    }

    private void crumb(String label, Runnable run) {
        Button b = button(label, run);
        b.setPadding(Ui.dp(a, 10), 0, Ui.dp(a, 10), 0);
        crumbs.addView(b, -2, Ui.dp(a, 40));
    }

    private void refresh() {
        status.setVisibility(status.getText().length() == 0 ? View.GONE : View.VISIBLE);
        int columns = prefs.getBoolean("fm.grid", false) ? 3 : 1;
        grid.setNumColumns(columns);
        adapter.notifyDataSetChanged();
        bar.removeAllViews();
        select.removeAllViews();
        header.setVisibility(picked.isEmpty() ? View.VISIBLE : View.GONE);
        crumbs.removeAllViews();
        tools.removeAllViews();
        ((View) home.getParent()).setVisibility(atHome ? View.VISIBLE : View.GONE);
        grid.setVisibility(atHome ? View.GONE : View.VISIBLE);
        grid.setVerticalSpacing(Ui.dp(a, 4));
        if (atHome) return;
        crumb("⌂", this::home);
        if (query == null) {
            String path = ROOT;
            crumb("▸ Internal storage", () -> open(ROOT));
            for (String part : folder.substring(ROOT.length()).split("/")) {
                if (part.isEmpty()) continue;
                path += "/" + part;
                String target = path;
                crumb("▸ " + part, () -> open(target));
            }
        }
        int sort = prefs.getInt("fm.sort", 0);
        boolean reverse = prefs.getBoolean("fm.reverse", false);
        tools.addView(text(items.size() + " items", 13, a.getColor(R.color.muted)),
                new LinearLayout.LayoutParams(0, -2, 1));
        tools.addView(button(new String[]{"Name", "Date", "Size"}[sort], () -> {
            prefs.edit().putInt("fm.sort", (sort + 1) % 3).apply();
            reload();
        }), Ui.dp(a, 72), Ui.dp(a, 40));
        tools.addView(button(reverse ? "↓" : "↑", () -> {
            prefs.edit().putBoolean("fm.reverse", !reverse).apply();
            reload();
        }), Ui.dp(a, 48), Ui.dp(a, 40));
        if (!picked.isEmpty()) {
            boolean all = picked.size() >= items.size();
            select.addView(button(all ? "●\nAll" : "○\nAll", () -> {
                picked.clear();
                if (!all) for (Item f : items) picked.add(f.path);
                refresh();
            }), Ui.dp(a, 64), Ui.dp(a, 60));
            select.addView(text(picked.size() + " selected", 20, a.getColor(R.color.ink)),
                    new LinearLayout.LayoutParams(0, -2, 1));
            select.addView(button("Cancel", () -> {
                picked.clear();
                refresh();
            }), Ui.dp(a, 76), -2);
            select.addView(button("☆", this::star), Ui.dp(a, 52), -2);
            tool("move", "Move", v -> cut(true));
            tool("copy", "Copy", v -> cut(false));
            tool("share", "Share", v -> share());
            if (heading.equals("Trash") && query != null) tool("restore", "Restore", v -> restore());
            tool("delete", "Delete", v -> delete());
            tool("more", "More", this::more);
        } else if (!clip.isEmpty() && query == null) {
            action("Paste " + clip.size() + " here", this::paste);
            action("Cancel", () -> {
                clip.clear();
                refresh();
            });
        } else if (query == null) {
            action("New folder", () -> ask("New folder", "", name ->
                    change("mkdir " + quote(folder + "/" + name))));
            action("Refresh", () -> open(folder));
        }
    }

    private void action(String label, Runnable run) {
        bar.addView(button(label, run), new LinearLayout.LayoutParams(0, Ui.dp(a, 56), 1));
    }

    private void tool(String kind, String label, View.OnClickListener run) {
        Button b = button(label, () -> {});
        b.setTextColor(a.getColor(R.color.ink));
        int size = Ui.dp(a, 24);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bitmap);
        c.scale(size / 24f, size / 24f);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(a.getColor(R.color.ink));
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.8f);
        if (kind.equals("move")) {
            c.drawRoundRect(3, 6, 21, 19, 2, 2, p);
            c.drawLines(new float[]{8, 13, 16, 13, 13, 10, 16, 13, 13, 16, 16, 13}, p);
        } else if (kind.equals("copy")) {
            c.drawRoundRect(4, 7, 16, 21, 2, 2, p);
            c.drawLines(new float[]{8, 3, 20, 3, 20, 3, 20, 17}, p);
        } else if (kind.equals("share")) {
            c.drawCircle(6, 12, 2.5f, p);
            c.drawCircle(17, 5, 2.5f, p);
            c.drawCircle(17, 19, 2.5f, p);
            c.drawLines(new float[]{8, 11, 15, 6, 8, 13, 15, 18}, p);
        } else if (kind.equals("delete")) {
            c.drawRect(6, 7, 18, 21, p);
            c.drawLines(new float[]{4, 7, 20, 7, 9, 4, 15, 4, 10, 10, 10, 18, 14, 10, 14, 18}, p);
        } else if (kind.equals("restore")) {
            c.drawArc(5, 5, 19, 19, -150, 300, false, p);
            c.drawLines(new float[]{5, 4, 6, 9, 6, 9, 11, 8}, p);
        } else {
            for (int y = 5; y <= 19; y += 7) c.drawCircle(12, y, 1, p);
        }
        b.setCompoundDrawablesWithIntrinsicBounds(null,
                new BitmapDrawable(a.getResources(), bitmap), null, null);
        b.setOnClickListener(run);
        bar.addView(b, new LinearLayout.LayoutParams(0, Ui.dp(a, 66), 1));
    }

    private void more(View anchor) {
        PopupMenu menu = new PopupMenu(dialog.getContext(), anchor);
        String[] names = {"Copy path to clipboard", "Details", "Rename", "Compress", "Open on TV",
                "Save to phone"};
        for (int i = 0; i < names.length; i++) {
            if ((i == 2 || i == 4) && picked.size() != 1) continue;
            menu.getMenu().add(0, i, i, names[i]);
        }
        menu.setOnMenuItemClickListener(m -> {
            int i = m.getItemId();
            if (i == 0) {
                ((android.content.ClipboardManager) a.getSystemService(android.content.Context.CLIPBOARD_SERVICE)).setPrimaryClip(
                        android.content.ClipData.newPlainText("path",
                                android.text.TextUtils.join("\n", picked)));
            } else if (i == 1) details();
            else if (i == 2) rename();
            else if (i == 3) compress();
            else if (i == 4) {
                for (Item f : items) if (picked.contains(f.path)) play(f);
            } else save();
            return true;
        });
        menu.show();
    }

    private String selection() {
        StringBuilder all = new StringBuilder();
        for (String path : picked) all.append(' ').append(quote(path));
        return all.toString();
    }

    private void details() {
        String where = android.text.TextUtils.join("\n", picked);
        s.run("du -shc" + selection() + " | tail -n 1", out -> Dialogs.notice(a, "Details",
                where + "\n\nSize on TV: " + out.trim().split("\\s+")[0]));
    }

    private void compress() {
        String first = picked.iterator().next();
        String parent = first.substring(0, first.lastIndexOf('/'));
        StringBuilder names = new StringBuilder();
        for (String path : picked) {
            if (!path.startsWith(parent + "/")) {
                Dialogs.notice(a, "Compress", "Select items from one folder.");
                return;
            }
            names.append(' ').append(quote("./" + path.substring(parent.length() + 1)));
        }
        String list = names.toString();
        ask("Archive name", "archive", name -> {
            String to = quote(parent + "/" + name + ".tar.gz");
            change("if [ -e " + to + " ]; then echo That name is taken; else cd " + quote(parent)
                    + " && tar -czf " + to + list + "; fi");
        });
    }

    private Set<String> stars() {
        return new LinkedHashSet<>(prefs.getStringSet("fm.stars", new HashSet<String>()));
    }

    /** Adds the selection to Favorites, or removes it if all of it is there already. */
    private void star() {
        Set<String> set = stars();
        boolean remove = set.containsAll(picked);
        if (remove) set.removeAll(picked);
        else set.addAll(picked);
        prefs.edit().putStringSet("fm.stars", set).apply();
        Toast.makeText(a, remove ? "Removed from Favorites" : "Added to Favorites",
                Toast.LENGTH_SHORT).show();
        picked.clear();
        refresh();
    }

    private void share() {
        ArrayList<android.net.Uri> uris = new ArrayList<>();
        ArrayDeque<Item> waiting = new ArrayDeque<>();
        for (Item f : items) if (!f.dir && picked.contains(f.path)) waiting.add(f);
        if (waiting.isEmpty() || android.os.Build.VERSION.SDK_INT < 29) {
            Dialogs.notice(a, "Share", "Select files. Sharing needs Android 10 or newer.");
            return;
        }
        picked.clear();
        refresh();
        fetch(waiting, uris);
    }

    /** Copies files to the phone one at a time, then opens the share sheet. */
    @android.annotation.TargetApi(29)
    private void fetch(ArrayDeque<Item> waiting, ArrayList<android.net.Uri> uris) {
        Item f = waiting.poll();
        if (f == null) {
            android.content.Intent send = new android.content.Intent(
                    android.content.Intent.ACTION_SEND_MULTIPLE).setType("*/*")
                    .putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(android.content.Intent.createChooser(send, "Share"));
            return;
        }
        Toast.makeText(a, "Getting " + f.name, Toast.LENGTH_SHORT).show();
        android.content.ContentValues values = new android.content.ContentValues();
        values.put("_display_name", f.name);
        values.put("mime_type", type(f.name));
        values.put("relative_path", "Download/DropTV");
        try {
            android.net.Uri uri = a.getContentResolver().insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            s.download("cat " + quote(f.path), a.getContentResolver().openOutputStream(uri), error -> {
                if (error.isEmpty()) {
                    uris.add(uri);
                    fetch(waiting, uris);
                } else {
                    a.getContentResolver().delete(uri, null, null);
                    Dialogs.notice(a, "Share", error);
                }
            });
        } catch (java.io.IOException | RuntimeException e) {
            Dialogs.notice(a, "Share", String.valueOf(e.getMessage()));
        }
    }

    private void toggle(Item f) {
        String path = f.path;
        if (!picked.remove(path)) picked.add(path);
        refresh();
    }

    private void cut(boolean move) {
        moving = move;
        clip.clear();
        clip.addAll(picked);
        picked.clear();
        refresh();
    }

    /** Runs a command that changes files, shows anything it prints, then reloads. */
    private void change(String command) {
        status.setText("Working…");
        status.setVisibility(View.VISIBLE);
        s.run(command, out -> {
            if (!out.trim().isEmpty()) Dialogs.notice(a, "Files", out.trim());
            reload();
        });
    }

    private void paste() {
        StringBuilder command = new StringBuilder();
        for (String from : clip) {
            if ((folder + "/").startsWith(from + "/")) {
                Dialogs.notice(a, "Files", "A folder cannot go inside itself.");
                return;
            }
            String to = quote(folder + from.substring(from.lastIndexOf('/')));
            command.append("if [ -e " + to + " ]; then echo Already here: " + to + "; else "
                    + (moving ? "mv " : "cp -r ") + quote(from) + " " + to + "; fi; ");
        }
        clip.clear();
        change(command.toString());
    }

    private void delete() {
        List<String> chosen = new ArrayList<>(picked);
        AlertDialog.Builder b = Dialogs.prompt(a, "Delete " + chosen.size() + " item(s)?",
                "Delete forever cannot be undone.").setNegativeButton(R.string.cancel, null)
                .setPositiveButton("Delete forever", (d, w) -> {
                    StringBuilder command = new StringBuilder("rm -rf --");
                    for (String path : chosen) command.append(' ').append(quote(path));
                    change(command.toString());
                });
        if (!chosen.get(0).startsWith(TRASH)) {
            b.setNeutralButton("Move to Trash", (d, w) -> {
                StringBuilder command = new StringBuilder();
                for (int i = 0; i < chosen.size(); i++) {
                    String path = chosen.get(i);
                    String slot = TRASH + "/" + System.currentTimeMillis() + "-" + i;
                    prefs.edit().putString("trash:" + slot + path.substring(path.lastIndexOf('/')), path).apply();
                    command.append("mkdir -p " + quote(slot) + " && mv " + quote(path) + " " + quote(slot) + "/; ");
                }
                change(command.toString());
            });
        }
        Dialogs.show(b);
    }

    private void restore() {
        StringBuilder command = new StringBuilder();
        for (String path : picked) {
            String to = prefs.getString("trash:" + path,
                    ROOT + "/Download" + path.substring(path.lastIndexOf('/')));
            command.append("if [ -e " + quote(to) + " ]; then echo Already exists: " + quote(to)
                    + "; else mv " + quote(path) + " " + quote(to) + "; fi; ");
        }
        change(command.toString());
    }

    private interface Named { void use(String name); }

    private void ask(String heading, String start, Named named) {
        EditText input = new EditText(a);
        input.setSingleLine(true);
        input.setTextColor(a.getColor(R.color.ink));
        input.setText(start);
        Dialogs.show(Dialogs.prompt(a, heading, null).setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton("OK", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty() || name.contains("/") || name.equals(".") || name.equals("..")) {
                        Dialogs.notice(a, "Files", "That name cannot be used.");
                    } else named.use(name);
                }));
    }

    private void rename() {
        String path = picked.iterator().next();
        String old = path.substring(path.lastIndexOf('/') + 1);
        ask("Rename", old, name -> {
            String to = quote(path.substring(0, path.lastIndexOf('/') + 1) + name);
            change("if [ -e " + to + " ]; then echo That name is taken; else mv "
                    + quote(path) + " " + to + "; fi");
        });
    }

    private static String type(String name) {
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String found = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return found == null ? "application/octet-stream" : found;
    }

    private void play(Item f) {
        String uri = "file://" + android.net.Uri.encode(f.path, "/");
        s.run("am start -a android.intent.action.VIEW -d " + quote(uri) + " -t " + quote(type(f.name)),
                out -> {
            if (out.contains("Error")) Dialogs.notice(a, "Couldn’t open", out.trim());
            else Toast.makeText(a, "Opening on TV", Toast.LENGTH_SHORT).show();
        });
    }

    private void save() {
        for (Item f : items) {
            String path = f.path;
            if (!f.dir && picked.contains(path)) {
                Extras.save(a, s, "cat " + quote(path), f.name, type(f.name));
            }
        }
        picked.clear();
        refresh();
    }

    private void settings() {
        String[] names = {"Grid view", "Show hidden files", "Picture thumbnails", "Sort by name / date / size"};
        String[] keys = {"fm.grid", "fm.hidden", "fm.thumbs"};
        String[] labels = names.clone();
        for (int i = 0; i < 3; i++) {
            labels[i] += prefs.getBoolean(keys[i], i == 2) ? "  •  On" : "  •  Off";
        }
        int sort = prefs.getInt("fm.sort", 0);
        labels[3] = "Sorted by " + new String[]{"name", "date", "size"}[sort];
        Dialogs.show(Dialogs.prompt(a, "Settings", null).setItems(labels, (d, i) -> {
            if (i == 3) prefs.edit().putInt("fm.sort", (sort + 1) % 3).apply();
            else prefs.edit().putBoolean(keys[i], !prefs.getBoolean(keys[i], i == 2)).apply();
            if (i == 2) thumbs.clear();
            reload();
        }).setNegativeButton("Close", null));
    }

    /** Loads one small picture at a time so browsing stays responsive. */
    private void thumbnail(String path, Item f) {
        if (loading || !dialog.isShowing() || !prefs.getBoolean("fm.thumbs", true)
                || f.size > 3_000_000 || !type(f.name).startsWith("image/")
                || thumbs.containsKey(path)) return;
        loading = true;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        s.download("cat " + quote(path), bytes, error -> {
            loading = false;
            byte[] data = bytes.toByteArray();
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, options);
            options.inSampleSize = Math.max(1, Math.max(options.outWidth, options.outHeight) / 160);
            options.inJustDecodeBounds = false;
            if (thumbs.size() > 80) thumbs.clear();
            // A null entry records a failure, so it is not requested again.
            thumbs.put(path, BitmapFactory.decodeByteArray(data, 0, data.length, options));
            adapter.notifyDataSetChanged();
        });
    }

    /** A folder shape, or a colored tile labelled with the file type. */
    private Drawable icon(Item f) {
        int size = Ui.dp(a, 48);
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(size / 48f, size / 48f);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (f.dir) {
            p.setColor(0xFF7B63F2);
            c.drawRoundRect(4, 8, 24, 22, 4, 4, p);
            p.setColor(0xFF9D89FF);
            c.drawRoundRect(4, 14, 44, 40, 5, 5, p);
        } else {
            String kind = type(f.name);
            p.setColor(kind.startsWith("image/") ? 0xFF2E9E86 : kind.startsWith("video/") ? 0xFFD0566A
                    : kind.startsWith("audio/") ? 0xFFC9822F : f.name.endsWith(".apk") ? 0xFF4C9A45 : 0xFF56597A);
            c.drawRoundRect(8, 4, 40, 44, 6, 6, p);
            String ext = f.name.contains(".") ? f.name.substring(f.name.lastIndexOf('.') + 1) : "";
            p.setColor(Color.WHITE);
            p.setTextSize(10);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText(ext.substring(0, Math.min(4, ext.length())).toUpperCase(Locale.ROOT), 24, 30, p);
        }
        return new BitmapDrawable(a.getResources(), b);
    }
}
