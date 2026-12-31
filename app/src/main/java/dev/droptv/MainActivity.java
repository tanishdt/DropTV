package dev.droptv;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.transition.ChangeBounds;
import android.transition.TransitionManager;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayDeque;
import java.util.List;

public final class MainActivity extends Activity {
    private static final int SEND = 101, INSTALL = 102;
    private EditText ip, port;
    private TextView title, subtitle, result, percent;
    private ProgressBar progress;
    private Button connect;
    private ScrollView home;
    private View logs, send, install;
    private LogPanel panel;
    private Link link;
    private AlertDialog picker;
    private Updates updates;
    private String targetAddress, targetModel;
    private boolean showLogs;
    private int lastMode = -1;
    private final ArrayDeque<Intent> queue = new ArrayDeque<>();
    private boolean sawBusy;
    private boolean managing;
    private ManagePanel manage;

    // Keep the same bound service across a rotation, without retaining the old Activity.
    private static final class Link implements ServiceConnection {
        TransferService service;
        Selection selection;
        Runnable render;

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((TransferService.LocalBinder) binder).service();
            service.listener = render;
            if (render != null) render.run();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            service = null;
            if (render != null) render.run();
        }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);
        fitWindow();
        home = findViewById(R.id.home);
        logs = findViewById(R.id.logs);
        ip = findViewById(R.id.ip);
        port = findViewById(R.id.port);
        title = findViewById(R.id.heading);
        subtitle = findViewById(R.id.subtitle);
        result = findViewById(R.id.result);
        progress = findViewById(R.id.progress);
        percent = findViewById(R.id.percent);
        connect = findViewById(R.id.connect);
        send = findViewById(R.id.send);
        install = findViewById(R.id.install);
        panel = new LogPanel(this);
        manage = new ManagePanel(this, findViewById(R.id.manage), new ManagePanel.Host() {
            @Override public TransferService service() { return link.service; }
            @Override public void connectTo(String endpoint) {
                if (link.service == null || link.service.busy()) return;
                if (link.service.connected()) link.service.disconnect();
                String[] parts = endpoint.split(":");
                ip.setText(parts[0]);
                port.setText(parts[1]);
                home.postDelayed(MainActivity.this::connectionAction, 500);
                tab(false, true);
            }
        });
        findViewById(R.id.manage_tab).setOnClickListener(v -> showManage());
        updates = new Updates(this);
        if (state != null) {
            targetAddress = state.getString("targetAddress");
            targetModel = state.getString("targetModel");
        }

        SharedPreferences prefs = getSharedPreferences("tv", MODE_PRIVATE);
        ip.setText(prefs.getString("ip", ""));
        port.setText(prefs.getString("port", "5555"));
        port.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            connect.performClick();
            return true;
        });
        findViewById(R.id.about).setOnClickListener(v -> Dialogs.about(this, updates));
        findViewById(R.id.help).setOnClickListener(v ->
                Dialogs.show(Dialogs.prompt(this, getString(R.string.help), null)
                        .setMessage(R.string.instructions).setPositiveButton("Got it", null)
                        .setNegativeButton(R.string.updates, (d, w) -> updates.checkNow())));
        findViewById(R.id.retry).setOnClickListener(v -> {
            TransferService service = link.service;
            if (service != null && !service.busy() && service.retry != null) begin(service.retry);
        });
        findViewById(R.id.home_tab).setOnClickListener(v -> tab(false, true));
        findViewById(R.id.logs_tab).setOnClickListener(v -> tab(true, true));
        connect.setOnClickListener(v -> connectionAction());
        send.setOnClickListener(v -> choose(SEND));
        findViewById(R.id.my_tvs).setOnClickListener(v -> showTvs());
        install.setOnClickListener(v -> choose(INSTALL));

        link = (Link) getLastNonConfigurationInstance();
        if (link == null) {
            link = new Link();
            getApplicationContext().bindService(new Intent(this, TransferService.class),
                    link, Context.BIND_AUTO_CREATE);
        }
        link.render = this::render;
        if (link.service != null) link.service.listener = link.render;
        tab(state != null && state.getBoolean("logs"), false);
        render();
        if (link.selection != null) review(link.selection);
    }

    private void fitWindow() {
        View root = findViewById(R.id.root);
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets padding = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(padding.left, padding.top, padding.right, 0);
                View bottom = findViewById(R.id.bottom_inset);
                ViewGroup.LayoutParams params = bottom.getLayoutParams();
                if (params.height != padding.bottom) {
                    params.height = padding.bottom;
                    bottom.setLayoutParams(params);
                }
                return WindowInsets.CONSUMED;
            });
        }
        if (getResources().getConfiguration().screenWidthDp > 560) {
            findViewById(R.id.pages).getLayoutParams().width =
                    Math.round(560 * getResources().getDisplayMetrics().density);
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("logs", showLogs);
        state.putString("targetAddress", targetAddress);
        state.putString("targetModel", targetModel);
    }

    @Override protected void onResume() {
        super.onResume();
        updates.resume();
    }

    @Override protected void onPause() {
        updates.pause();
        super.onPause();
    }

    boolean canPrompt() {
        return hasWindowFocus() && !isFinishing() && !isDestroyed()
                && link.selection == null && (picker == null || !picker.isShowing())
                && (link.service == null || !link.service.busy());
    }

    @Override public Object onRetainNonConfigurationInstance() { return link; }

    @Override protected void onDestroy() {
        updates.destroy();
        if (picker != null) {
            picker.setOnDismissListener(null);
            picker.dismiss();
        }
        link.render = null;
        if (link.service != null) link.service.listener = null;
        if (!isChangingConfigurations()) getApplicationContext().unbindService(link);
        super.onDestroy();
    }

    private void showManage() {
        hideKeyboard();
        managing = true;
        showLogs = false;
        home.setVisibility(View.GONE);
        logs.setVisibility(View.GONE);
        findViewById(R.id.manage).setVisibility(View.VISIBLE);
        findViewById(R.id.home_tab).setSelected(false);
        findViewById(R.id.logs_tab).setSelected(false);
        findViewById(R.id.manage_tab).setSelected(true);
        manage.refresh(true);
    }

    private void tab(boolean selectLogs, boolean animate) {
        if (animate && !managing && showLogs == selectLogs) return;
        managing = false;
        findViewById(R.id.manage).setVisibility(View.GONE);
        findViewById(R.id.manage_tab).setSelected(false);
        if (animate) hideKeyboard();
        showLogs = selectLogs;
        View selected = showLogs ? logs : home;
        View hidden = showLogs ? home : logs;
        hidden.animate().cancel();
        hidden.setVisibility(View.GONE);
        selected.setVisibility(View.VISIBLE);
        if (animate) {
            selected.setAlpha(0.5f);
            selected.setTranslationY(8 * getResources().getDisplayMetrics().density);
            selected.animate().translationY(0).alpha(1).setDuration(190).start();
        }
        findViewById(R.id.home_tab).setSelected(!showLogs);
        findViewById(R.id.logs_tab).setSelected(showLogs);
        if (showLogs) panel.render();
    }

    private void connectionAction() {
        TransferService service = link.service;
        if (service == null) return;
        if (service.busy()) {
            queue.clear();
            service.cancel();
        } else if (service.connected()) {
            service.disconnect();
        } else {
            try {
                Endpoint endpoint = new Endpoint(ip.getText().toString(), port.getText().toString());
                hideKeyboard();
                begin(new Intent(this, TransferService.class).setAction(TransferService.CONNECT)
                        .putExtra("ip", endpoint.ip).putExtra("port", String.valueOf(endpoint.port)));
            } catch (IllegalArgumentException e) {
                message(e.getMessage(), true);
            }
        }
    }

    private void showTvs() {
        if (link.service == null || link.service.busy() || link.service.connected()) return;
        hideKeyboard();
        picker = TvStore.pick(this, (address, number) -> {
            ip.setText(address);
            port.setText(String.valueOf(number));
            connectionAction();
        });
    }

    private void choose(int request) {
        if (link.service == null || !link.service.connected()) {
            home.smoothScrollTo(0, 0);
            message("Connect to your TV first.", true);
            ip.requestFocus();
            return;
        }
        if (link.service.busy()) return;
        // Keep the destination across process recreation while DocumentsUI is on top.
        targetAddress = link.service.address;
        targetModel = link.service.model;
        if (request == INSTALL) {
            picker = Dialogs.source(this, index -> {
                if (index == 0) review(new Selection(TransferService.APPS, null));
                else pickFiles(INSTALL);
            });
        } else pickFiles(SEND);
    }

    private void pickFiles(int request) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, request);
    }

    @Override protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request, code, data);
        updates.onResult(request);
        if (code != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (request == LogPanel.EXPORT) {
            if (uri != null) panel.export(uri);
            return;
        }
        if (request != SEND && request != INSTALL) return;
        ClipData files = data.getClipData();
        if (files == null && uri != null) files = ClipData.newRawUri("selection", uri);
        if (files == null || files.getItemCount() == 0) return;
        review(new Selection(request == INSTALL ? TransferService.INSTALL : TransferService.SEND, files));
    }

    private void review(Selection selection) {
        link.selection = selection;
        AlertDialog loading = Dialogs.show(Dialogs.prompt(this, "Loading selection…", null)
                .setNegativeButton(R.string.cancel, null));
        picker = loading;
        loading.setOnDismissListener(d -> {
            if (picker == loading) link.selection = null;
        });
        new Thread(() -> {
            try {
                selection.load(getApplicationContext());
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !loading.isShowing()) return;
                    loading.setOnDismissListener(null);
                    loading.dismiss();
                    picker = selection.review(this, this::sendSelection);
                    picker.setOnDismissListener(d -> {
                        if (link.selection == selection) link.selection = null;
                    });
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !loading.isShowing()) return;
                    loading.dismiss();
                    message("Couldn’t read the selection. Try the file picker.", true);
                });
            }
        }, "droptv-picker").start();
    }

    private void sendSelection(Intent task) {
        link.selection = null;
        if (targetAddress == null && link.service != null && link.service.connected()) {
            targetAddress = link.service.address;
            targetModel = link.service.model;
        }
        if (targetAddress == null || (link.service != null && link.service.busy())) {
            message("Connect to your TV and try again.", true);
            return;
        }
        List<String[]> tvs = TvStore.targets(this);
        if (tvs.size() < 2) {
            task.putExtra("targetAddress", targetAddress).putExtra("targetModel", targetModel);
            begin(task);
        } else chooseTvs(task, tvs);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED &&
                !getSharedPreferences("tv", MODE_PRIVATE).getBoolean("asked", false)) {
            getSharedPreferences("tv", MODE_PRIVATE).edit().putBoolean("asked", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 104);
        }
    }

    private void chooseTvs(Intent task, List<String[]> tvs) {
        String[] names = new String[tvs.size()];
        boolean[] on = new boolean[names.length];
        for (int i = 0; i < names.length; i++) {
            names[i] = TvStore.label(this, tvs.get(i)[1], tvs.get(i)[0]) + "\n" + tvs.get(i)[1];
            on[i] = tvs.get(i)[1].equals(targetAddress);
        }
        picker = Dialogs.show(Dialogs.prompt(this, "Send to", "TVs receive one after another.")
                .setMultiChoiceItems(names, on, (d, i, checked) -> on[i] = checked)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.send, (d, w) -> {
                    queue.clear();
                    for (int i = 0; i < on.length; i++) {
                        if (!on[i]) continue;
                        queue.add(new Intent(task).putExtra("targetAddress", tvs.get(i)[1])
                                .putExtra("targetModel", tvs.get(i)[0]));
                    }
                    Intent first = queue.poll();
                    if (first != null) {
                        sawBusy = false;
                        begin(first);
                    }
                }));
    }

    private void begin(Intent request) {
        try {
            startForegroundService(request);
            home.smoothScrollTo(0, 0);
        } catch (RuntimeException e) {
            TransferService.LOG.add("Error • " + e);
            message("Couldn’t start the task. See Logs for details.", true);
        }
    }

    private void render() {
        if (showLogs) panel.scheduleRefresh();
        if (managing) manage.refresh(false);
        TransferService service = link.service;
        connect.setEnabled(service != null);
        boolean busy = service != null && service.busy();
        findViewById(R.id.retry).setVisibility(!busy && service != null && service.retry != null
                ? View.VISIBLE : View.GONE);
        if (busy) sawBusy = true;
        else if (sawBusy && service != null && !queue.isEmpty()) {
            sawBusy = false;
            findViewById(R.id.root).post(() -> {
                Intent next = queue.poll();
                if (next != null) begin(next);
            });
        }
        boolean ready = service != null && service.connected();
        int mode = busy ? 2 : ready ? 1 : 0;
        if (mode != lastMode) {
            if (lastMode != -1 && home.isShown() && home.isLaidOut()) {
                TransitionManager.beginDelayedTransition((ViewGroup) home.getChildAt(0),
                        new ChangeBounds().setDuration(210));
            }
            lastMode = mode;
            findViewById(R.id.fields).setVisibility(mode == 0 ? View.VISIBLE : View.GONE);
            findViewById(R.id.my_tvs).setVisibility(mode == 0 ? View.VISIBLE : View.GONE);
            findViewById(R.id.progress_area).setVisibility(busy ? View.VISIBLE : View.GONE);
            connect.setText(busy ? R.string.cancel : ready ? R.string.disconnect : R.string.connect);
            connect.setBackgroundResource(mode == 0 ? R.drawable.primary : R.drawable.secondary);
            connect.setTextColor(mode == 0 ? 0xffffffff : getColor(R.color.accent));
            for (View tile : new View[]{send, install}) {
                tile.setEnabled(!busy);
                tile.animate().alpha(busy ? 0.5f : 1f).setDuration(170).start();
            }
        }
        if (busy) {
            subtitle.setTextColor(getColor(R.color.muted));
            if (!service.stage.contentEquals(title.getText())) title.setText(service.stage);
            String info = service.detail.isEmpty() ? service.address : service.detail;
            if (!info.contentEquals(subtitle.getText())) subtitle.setText(info);
            subtitle.setVisibility(info.isEmpty() ? View.GONE : View.VISIBLE);
            progress.setIndeterminate(service.percent < 0);
            if (service.percent >= 0) progress.setProgress(service.percent, true);
            percent.setText(service.percent < 0 ? "" : service.percent + "%");
        } else {
            title.setText(ready ? service.model : getString(R.string.connect_heading));
            subtitle.setText(ready ? "Connected  •  " + service.address : getString(R.string.network_hint));
            subtitle.setTextColor(getColor(ready ? R.color.teal : R.color.muted));
            subtitle.setVisibility(View.VISIBLE);
        }
        if (service != null) message(service.result, service.error);
    }

    private void message(String value, boolean error) {
        if (value.isEmpty() && result.getVisibility() == View.GONE) return;
        result.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
        result.setTextColor(getColor(error ? R.color.danger : R.color.teal));
        result.setText(value);
    }

    private void hideKeyboard() {
        findViewById(R.id.root).requestFocus();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(ip.getWindowToken(), 0);
    }
}
