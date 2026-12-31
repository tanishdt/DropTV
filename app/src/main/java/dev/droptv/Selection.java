package dev.droptv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Button;

import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.LinearLayout;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;

/** Retained across rotation. No Activity, dialog or package contents are retained here. */
final class Selection {
    private final String action;
    private final List<Uri> documents = new ArrayList<>();
    private final List<String> ids = new ArrayList<>();
    private String[] labels;
    private boolean[] selected;

    Selection(String action, ClipData files) {
        this.action = action;
        if (files == null) return;
        LinkedHashSet<Uri> unique = new LinkedHashSet<>();
        for (int i = 0; i < files.getItemCount(); i++) {
            Uri uri = files.getItemAt(i).getUri();
            if (uri != null && "content".equals(uri.getScheme())) unique.add(uri);
        }
        documents.addAll(unique);
    }

    // Called off the UI thread. A slow provider can finish after a rotation.
    synchronized void load(Context context) {
        if (labels != null) return;
        List<String> names = new ArrayList<>();
        if (TransferService.APPS.equals(action)) {
            for (PhoneApps app : PhoneApps.available(context)) {
                ids.add(app.id);
                names.add(app.title);
            }
        } else {
            for (Uri uri : documents) {
                try {
                    names.add(new Documents(context.getContentResolver(), uri).name);
                } catch (IOException | RuntimeException e) {
                    names.add("Unavailable • " + uri.getLastPathSegment());
                }
            }
        }
        labels = names.toArray(new String[0]);
        selected = new boolean[labels.length];
        if (!documents.isEmpty()) Arrays.fill(selected, true);
    }

    AlertDialog review(Activity activity, Consumer<Intent> start) {
        boolean phone = TransferService.APPS.equals(action);
        int title = phone ? R.string.phone_apps : TransferService.SEND.equals(action)
                ? R.string.review_files : R.string.review_packages;
        AlertDialog.Builder builder = Dialogs.prompt(activity, activity.getString(title),
                phone ? activity.getString(R.string.app_warning) : null)
                .setNegativeButton(R.string.cancel, null);
        if (labels.length == 0) {
            return Dialogs.show(builder.setMessage(phone ? "No launcher apps found on this phone."
                    : "Select files from the Android file picker."));
        }
        if (phone) return apps(activity, builder, start);
        AlertDialog dialog = Dialogs.show(builder.setMultiChoiceItems(labels, selected, (d, i, checked) -> {
            selected[i] = checked;
            update((AlertDialog) d);
        }).setPositiveButton(R.string.send, (d, which) -> start.accept(request(activity))));
        update(dialog);
        return dialog;
    }

    private AlertDialog apps(Activity a, AlertDialog.Builder builder, Consumer<Intent> start) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), 0);
        EditText search = new EditText(builder.getContext());
        search.setHint("Search apps");
        search.setSingleLine(true);
        Button mode = new Button(builder.getContext(), null, android.R.attr.borderlessButtonStyle);
        mode.setText("Grid view");
        GridView grid = new GridView(a);
        grid.setId(android.R.id.list);
        box.addView(search, -1, -2);
        box.addView(mode, -2, -2);
        box.addView(grid, -1, Ui.dp(a, 360));
        List<Integer> shown = new ArrayList<>();
        Map<String, Drawable> icons = new HashMap<>();
        AlertDialog[] dialog = new AlertDialog[1];
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int p) { return labels[shown.get(p)]; }
            @Override public long getItemId(int p) { return shown.get(p); }
            @Override public View getView(int p, View old, ViewGroup parent) {
                int i = shown.get(p);
                String id = ids.get(i);
                if (!icons.containsKey(id)) {
                    try {
                        icons.put(id, a.getPackageManager().getApplicationIcon(id));
                    } catch (PackageManager.NameNotFoundException e) {
                        icons.put(id, null);
                    }
                }
                return Ui.row(a, icons.get(id), labels[i].split("\n")[0], id,
                        grid.getNumColumns() > 1, selected[i]);
            }
        };
        Runnable filter = () -> {
            String q = search.getText().toString().toLowerCase(Locale.ROOT);
            shown.clear();
            for (int i = 0; i < labels.length; i++) {
                if (labels[i].toLowerCase(Locale.ROOT).contains(q)) shown.add(i);
            }
            adapter.notifyDataSetChanged();
        };
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, p, id) -> {
            int i = shown.get(p);
            selected[i] = !selected[i];
            adapter.notifyDataSetChanged();
            update(dialog[0]);
        });
        mode.setOnClickListener(v -> {
            boolean list = mode.getText().toString().startsWith("Grid");
            grid.setNumColumns(list ? 3 : 1);
            mode.setText(list ? "List view" : "Grid view");
            grid.setAdapter(adapter);
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int b, int c, int d) {}
            @Override public void onTextChanged(CharSequence s, int b, int c, int d) { filter.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        filter.run();
        dialog[0] = Dialogs.show(builder.setView(box)
                .setPositiveButton(R.string.send, (d, w) -> start.accept(request(a))));
        update(dialog[0]);
        return dialog[0];
    }

    private void update(AlertDialog dialog) {
        int count = 0;
        for (boolean checked : selected) if (checked) count++;
        Button button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        button.setEnabled(count > 0);
        button.setAlpha(count > 0 ? 1f : 0.45f);
        button.setText(dialog.getContext().getString(R.string.send_count, count));
    }

    private Intent request(Context context) {
        Intent task = new Intent(context, TransferService.class).setAction(action);
        if (TransferService.APPS.equals(action)) {
            List<String> chosen = new ArrayList<>();
            for (int i = 0; i < selected.length; i++) if (selected[i]) chosen.add(ids.get(i));
            return task.putExtra(TransferService.APPS, chosen.toArray(new String[0]));
        }
        ClipData batch = null;
        for (int i = 0; i < selected.length; i++) {
            if (!selected[i]) continue;
            if (batch == null) batch = ClipData.newRawUri("selection", documents.get(i));
            else batch.addItem(new ClipData.Item(documents.get(i)));
        }
        task.setClipData(batch);
        return task.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }
}
