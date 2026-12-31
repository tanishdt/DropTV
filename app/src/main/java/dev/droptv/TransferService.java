package dev.droptv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.Intent;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongConsumer;

import dev.droptv.adb.AdbClient;
import dev.droptv.files.FileSender;
import dev.droptv.install.Installer;

/**
 * The activity binds for UI state. Only an explicit operation keeps the service
 * started and in the foreground. All ADB traffic is serialized on one worker.
 */
public final class TransferService extends Service {
    static final String CONNECT = "connect", SEND = "send", INSTALL = "install", APPS = "apps";
    static final EventLog LOG = new EventLog();
    private static final String CHANNEL = "transfers";
    private static final int NOTIFICATION = 42;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile AdbClient client;
    private NotificationManager notifications;
    private PowerManager.WakeLock wakeLock;
    private Job active;
    private int lastStart;
    private boolean destroyed;

    // Main-thread UI state. An empty model means there is no established connection.
    String model = "", address = "", stage = "", detail = "", result = "";
    boolean error;
    int percent = -1;
    Runnable listener;
    Intent retry;

    final class LocalBinder extends Binder {
        TransferService service() { return TransferService.this; }
    }

    @Override public IBinder onBind(Intent intent) { return new LocalBinder(); }

    @Override public void onCreate() {
        super.onCreate();
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(
                CHANNEL, "TV activity", NotificationManager.IMPORTANCE_LOW));
        wakeLock = getSystemService(PowerManager.class).newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "droptv:operation");
        wakeLock.setReferenceCounted(false);
    }

    boolean busy() { return active != null; }
    boolean connected() { return !model.isEmpty(); }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        lastStart = startId;
        if ("dev.droptv.DISCONNECT".equals(intent.getAction())) {
            disconnect();
            return START_NOT_STICKY;
        }
        if (busy()) return START_NOT_STICKY;
        active = new Job(intent);
        retry = null;
        error = false;
        result = detail = "";
        percent = -1;
        stage = CONNECT.equals(intent.getAction()) ? "Connecting…" : "Preparing files…";
        startForeground(NOTIFICATION, notification());
        wakeLock.acquire(60 * 60 * 1000L);
        changed();
        worker.execute(active);
        return START_NOT_STICKY;
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle(stage).setContentText(detail.isEmpty() ? getString(R.string.app_name) : detail)
                .setSmallIcon(R.drawable.ic_tv).setContentIntent(open)
                .setProgress(100, Math.max(0, percent), percent < 0)
                .setOngoing(true).setOnlyAlertOnce(true).build();
    }

    private MediaMirror mirror;

    private void stopMirror() {
        if (mirror != null) mirror.stop();
    }

    void note(String message) {
        main.post(() -> LOG.add(message));
    }

    private Notification connectedNotification() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, TransferService.class).setAction("dev.droptv.DISCONNECT"),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle("Connected to " + model).setContentText(address)
                .setSmallIcon(R.drawable.ic_tv).setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Disconnect", stop).build())
                .setOngoing(true).setOnlyAlertOnce(true).build();
    }

    /** One shell command for the Manage tab; the result arrives on the main thread. */
    void run(String command, java.util.function.Consumer<String> done) {
        LOG.add("$ adb shell " + command);
        worker.execute(() -> {
            String out;
            try {
                if (client == null || client.isClosed()) throw new java.io.IOException("Connect to the TV first.");
                out = client.shell(command);
            } catch (java.io.IOException e) {
                out = "Error: " + e.getMessage();
            }
            String result = out;
            main.post(() -> done.accept(result));
        });
    }

    /** done receives "" on success, otherwise the reason. */
    void download(String command, java.io.OutputStream out, java.util.function.Consumer<String> done) {
        LOG.add("$ adb exec-out " + command);
        worker.execute(() -> {
            String error = "";
            try (java.io.OutputStream target = out) {
                if (client == null || client.isClosed()) throw new java.io.IOException("Connect to the TV first.");
                if (client.download(command, target) == 0) error = "The TV sent nothing.";
            } catch (java.io.IOException e) {
                // A half-read stream would corrupt the connection.
                if (client != null) client.close();
                error = String.valueOf(e.getMessage());
            }
            String result = error;
            main.post(() -> done.accept(result));
        });
    }

    // The key helper has its own connection and thread, so transfers never delay a button.
    private final ExecutorService keys = Executors.newSingleThreadExecutor();
    private AdbClient keyClient;
    private AdbClient.Input keyInput;
    private String keyAddress = "";
    private long keyFailed;

    /** Presses a TV key through the helper, or the slower shell command if it can't run. */
    void press(int code, java.util.function.Consumer<String> done) {
        String target = address;
        keys.execute(() -> {
            try {
                if (keyInput == null || !target.equals(keyAddress)) {
                    if (System.currentTimeMillis() - keyFailed < 60_000) {
                        throw new java.io.IOException("Helper unavailable");
                    }
                    startHelper(target);
                }
                if (code > 0) keyInput.write(String.valueOf(code));
                main.post(() -> done.accept(""));
            } catch (Exception e) {
                if (keyInput != null || keyClient != null) keyFailed = System.currentTimeMillis();
                stopHelper();
                main.post(() -> {
                    if (code > 0) run("input keyevent " + code, done);
                    else {
                        LOG.add("Fast remote unavailable: " + e.getMessage());
                        done.accept("");
                    }
                });
            }
        });
    }

    private void startHelper(String target) throws Exception {
        stopHelper();
        String[] parts = target.split(":");
        keyClient = new AdbClient(Identity.load());
        keyClient.connect(parts[0], Integer.parseInt(parts[1]), () -> {});
        String path = "/sdcard/droptv-helper.jar";
        try (java.io.InputStream jar = getAssets().open("droptv-helper.jar")) {
            keyClient.push(jar, path, sent -> {});
        }
        keyInput = keyClient.start("CLASSPATH=" + path + " app_process / Helper");
        keyAddress = target;
    }

    private void stopHelper() {
        if (keyClient != null) keyClient.close();
        keyClient = null;
        keyInput = null;
    }

    void disconnect() {
        keys.execute(this::stopHelper);
        if (busy()) return;
        AdbClient old = client;
        client = null;
        if (old != null) worker.execute(old::close);
        LOG.add("Disconnected from " + address);
        model = address = result = "";
        retry = null;
        stopMirror();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        changed();
    }

    void cancel() {
        Job job = active;
        if (job == null || job.cancelled) return;
        job.cancelled = true;
        stage = "Cancelling…";
        changed();
        // Allow cooperative cancellation first so the worker can remove a staged
        // file or abandon an install session. A stalled socket needs a hard close.
        main.postDelayed(() -> {
            if (active == job && client != null) client.close();
        }, connected() ? 2500 : 0);
    }

    private void changed() {
        if (!destroyed && listener != null) listener.run();
    }

    private void finish(Job job, String message, boolean failed) {
        if (destroyed || job != active) return;
        if (client == null || client.isClosed() || job.tvName.isEmpty()) {
            if (client != null) client.close();
            client = null;
            model = address = "";
        } else {
            model = job.tvName;
            address = job.endpoint;
        }
        error = failed;
        if (failed && job.preflight) retry = job.intent;
        LOG.add((failed ? "Error • " : "") + message);
        result = !failed && CONNECT.equals(job.action) && connected() ? "" : message;
        active = null;
        if (wakeLock.isHeld()) wakeLock.release();
        if (connected()) {
            startForeground(NOTIFICATION, connectedNotification());
            if (mirror == null) mirror = new MediaMirror(this, CHANNEL);
            mirror.start(address);
        } else {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelfResult(lastStart);
        }
        changed();
    }

    @Override public void onTimeout(int startId, int fgsType) {
        cancel();
        if (client != null) client.close();
        stopMirror();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        destroyed = true;
        stopMirror();
        listener = null;
        if (active != null) active.cancelled = true;
        if (client != null) client.close();
        worker.shutdownNow();
        if (wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    private final class Job implements Runnable, Installer.Device {
        final String action;
        final Intent intent;
        volatile boolean cancelled;
        boolean preflight;
        String tvName = model, endpoint = address;
        String file = "", previousStage = "";
        long lastUpdate, lastNotification;
        final Batch batch = new Batch();
        String lastItem;

        Job(Intent intent) {
            this.intent = intent;
            action = intent.getAction();
        }

        @Override public void run() {
            try {
                String message;
                if (CONNECT.equals(action)) {
                    Endpoint target = new Endpoint(intent.getStringExtra("ip"), intent.getStringExtra("port"));
                    tvName = connect(target);
                    getSharedPreferences("tv", MODE_PRIVATE).edit()
                            .putString("ip", target.ip).putString("port", String.valueOf(target.port)).apply();
                    message = "Connected to " + tvName + " at " + endpoint;
                } else {
                    prepareTransfer();
                    message = transfer();
                }
                main.post(() -> finish(this, message, batch.failed != 0));
            } catch (Exception failure) {
                boolean stopped = cancelled || failure instanceof CancellationException;
                String message = stopped ? "Cancelled." : explain(failure);
                if (preflight && !stopped) message += " Your selection is ready to retry.";
                if (batch.completed > 0 || batch.failed > 1) {
                    message += " " + batch.summary(!SEND.equals(action));
                }
                String finalMessage = message;
                main.post(() -> finish(this, finalMessage, !stopped));
            }
        }

        private String explain(Exception failure) {
            log(failure.toString());
            if (failure instanceof ConnectException || failure instanceof NoRouteToHostException) {
                return "Can’t reach the TV. Check Wi-Fi, the address and network debugging.";
            }
            String reason = failure.getMessage();
            if (reason == null || reason.trim().isEmpty()) return "Operation failed. Check Logs for details.";
            return reason.length() > 180 ? reason.substring(0, 177) + "…" : reason;
        }

        private void prepareTransfer() throws Exception {
            TransferTarget destination = new TransferTarget(intent.getStringExtra("targetAddress"),
                    intent.getStringExtra("targetModel"));
            preflight = true;
            progress("Checking TV connection", 0, -1);
            AdbClient existing = client;
            try {
                tvName = destination.prepare(endpoint,
                        existing == null || existing.isClosed() ? null : existing::probeModel, target -> {
                            checkCancelled();
                            if (existing != null) existing.close();
                            endpoint = target.toString();
                            progress("Reconnecting to TV", 0, -1);
                            return connect(target);
                        });
                checkCancelled();
                preflight = false;
            } finally {
                if (preflight && client != null) client.close();
            }
        }

        private String connect(Endpoint target) throws Exception {
            endpoint = target.toString();
            log("$ adb connect " + endpoint);
            client = new AdbClient(Identity.load());
            checkCancelled();
            client.connect(target.ip, target.port, () -> {
                log("Waiting for approval on the TV");
                progress("Allow debugging on your TV", 0, -1);
            });
            String name = shell("getprop ro.product.model");
            checkCancelled();
            String model = TransferTarget.name(name);
            TvStore.save(TransferService.this, target.ip, target.port, model);
            return model;
        }

        private String transfer() throws IOException {
            if (client == null || client.isClosed()) throw new IOException("Connect to the TV first.");
            ClipData files = intent.getClipData();
            String[] apps = intent.getStringArrayExtra(APPS);
            boolean phone = APPS.equals(action);
            int count = phone ? (apps == null ? 0 : apps.length)
                    : (files == null ? 0 : files.getItemCount());
            batch.run(count, i -> {
                String prefix = (i + 1) + "/" + count + "  ·  ";
                file = prefix + (phone ? apps[i] : "Reading selection");
                previousStage = "";
                progress("Preparing", 0, -1);
                if (phone) {
                    log("Installing " + file);
                    Installer.installApp(PhoneApps.packages(getPackageManager(), apps[i]),
                            this, this::progress);
                    lastItem = apps[i];
                } else {
                    Documents doc = new Documents(getContentResolver(), files.getItemAt(i).getUri());
                    file = prefix + doc.name;
                    if (SEND.equals(action)) {
                        log("Sending " + file);
                        progress("Sending files", 0, doc.size);
                        try (InputStream in = doc.open()) {
                            lastItem = FileSender.send(this, in, doc.name, doc.size,
                                    n -> progress("Sending files", n, doc.size));
                        }
                        log("Saved to /sdcard/Download/" + lastItem);
                        return;
                    }
                    log("Installing " + file);
                    doc.install(getCacheDir(), this, this::progress);
                    lastItem = doc.name;
                }
                log("Installed " + file);
            }, () -> cancelled, () -> client.isClosed(),
                    (i, e) -> log("Failed " + file + " • " + e));
            if (count > 1) return batch.summary(!SEND.equals(action));
            return SEND.equals(action) ? lastItem + " sent to Downloads."
                    : "Installed " + lastItem + " on your TV.";
        }

        @Override public String shell(String command) throws IOException {
            if (!command.startsWith("rm -f ") && !command.startsWith("pm install-abandon ")) {
                checkCancelled();
            }
            log("$ adb shell " + command);
            String output = client.shell(command);
            if (!output.trim().isEmpty()) log(output);
            return output;
        }

        @Override public void push(InputStream input, String path, LongConsumer progress) throws IOException {
            checkCancelled();
            log("$ adb push [stream] " + path);
            client.push(input, path, progress);
        }

        @Override public String stream(String command, InputStream input, long size,
                LongConsumer progress) throws IOException {
            checkCancelled();
            log("$ adb exec-in " + command);
            String output = client.exec(command, input, size, progress);
            if (!output.trim().isEmpty()) log(output);
            return output;
        }

        private void log(String text) {
            main.post(() -> {
                LOG.add(text);
                changed();
            });
        }

        private void checkCancelled() {
            if (cancelled) throw new CancellationException();
        }

        private void progress(String title, long sent, long total) {
            checkCancelled();
            long now = SystemClock.elapsedRealtime();
            if (previousStage.equals(title) && now - lastUpdate < 90 && sent != total) return;
            lastUpdate = now;
            previousStage = title;
            int value = total <= 0 ? -1 : (int) Math.min(100, sent * 100.0 / total);
            String info = file.isEmpty() ? endpoint : file;
            boolean notify = now - lastNotification > 500;
            if (notify) lastNotification = now;
            main.post(() -> {
                if (cancelled || active != this || destroyed) return;
                stage = title;
                detail = info;
                percent = value;
                if (notify && notifications.areNotificationsEnabled()) {
                    notifications.notify(NOTIFICATION, notification());
                }
                changed();
            });
        }
    }
}
