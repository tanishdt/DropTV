package dev.droptv;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import dev.droptv.adb.AdbClient;
import java.io.InputStream;

/** Shows what the TV is playing as a media notification on the phone. */
final class MediaMirror {
    private static final int ID = 77;
    private static final String PATH = "/sdcard/droptv-media.jar";

    private final Service service;
    private final TransferService tv;
    private final String channel;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile AdbClient client;
    private MediaSession session;
    private String running = "";

    MediaMirror(TransferService service, String channel) {
        this.service = service;
        this.tv = service;
        this.channel = channel;
    }

    void start(String address) {
        if (address.equals(running)) return;
        stop();
        running = address;
        session = new MediaSession(service, "DropTV");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { press(126); }
            @Override public void onPause() { press(127); }
            @Override public void onSkipToNext() { press(90); }
            @Override public void onSkipToPrevious() { press(89); }
            @Override public void onSeekTo(long to) {
                tv.run("CLASSPATH=" + PATH + " app_process / MediaHelper seek " + to, out -> {});
            }
        });
        new Thread(() -> watch(address), "droptv-media").start();
        readVolume();
    }

    private android.media.VolumeProvider volume;
    private final Runnable checkVolume = () -> readVolume();

    /** Tells Android the volume keys and slider belong to the TV while it plays. */
    private void readVolume() {
        MediaSession current = session;
        tv.run("media volume --stream 3 --get", out -> {
            if (current == null || current != session) return;
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("volume is (\\d+) in range \\[\\d+\\.\\.(\\d+)\\]").matcher(out);
            if (!m.find()) return;
            int level = Integer.parseInt(m.group(1));
            int max = Integer.parseInt(m.group(2));
            if (volume != null) {
                volume.setCurrentVolume(level);
                return;
            }
            volume = new android.media.VolumeProvider(
                    android.media.VolumeProvider.VOLUME_CONTROL_ABSOLUTE, max, level) {
                @Override public void onSetVolumeTo(int wanted) {
                    setCurrentVolume(wanted);
                    tv.run("media volume --stream 3 --set " + wanted, result -> {});
                }

                @Override public void onAdjustVolume(int direction) {
                    if (direction == 0) return;
                    int step = direction > 0 ? 1 : -1;
                    setCurrentVolume(Math.max(0, Math.min(getMaxVolume(), getCurrentVolume() + step)));
                    press(step > 0 ? 24 : 25);
                    main.removeCallbacks(checkVolume);
                    main.postDelayed(checkVolume, 1500);
                }
            };
            current.setPlaybackToRemote(volume);
        });
    }

    private void press(int code) {
        tv.press(code, out -> {});
    }

    private void watch(String address) {
        try {
            String[] parts = address.split(":");
            AdbClient own = new AdbClient(Identity.load());
            client = own;
            own.connect(parts[0], Integer.parseInt(parts[1]), () -> {});
            try (InputStream jar = service.getAssets().open("droptv-media.jar")) {
                own.push(jar, PATH, sent -> {});
            }
            own.watch("CLASSPATH=" + PATH + " app_process / MediaHelper",
                    line -> main.post(() -> {
                        if (client == own) show(line);
                    }));
        } catch (Exception e) {
            tv.note("Now playing unavailable: " + e.getMessage());
        }
    }

    private void show(String line) {
        NotificationManager manager = service.getSystemService(NotificationManager.class);
        String[] p = line.split("\t", 7);
        if (session == null) return;
        if (p.length < 7 || !p[0].equals("M")) {
            session.setActive(false);
            manager.cancel(ID);
            return;
        }
        try {
            boolean playing = p[1].equals("3");
            long position = Long.parseLong(p[2]);
            long length = Long.parseLong(p[4]);
            String title = p[6].isEmpty() ? "Playing on TV" : p[6];
            session.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, "On your TV")
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, length > 0 ? length : -1)
                    .build());
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                            | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SEEK_TO
                            | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                    .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                            position, playing ? Float.parseFloat(p[3]) : 0f)
                    .build());
            session.setActive(true);
            PendingIntent open = PendingIntent.getActivity(service, 0,
                    new Intent(service, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE);
            manager.notify(ID, new Notification.Builder(service, channel)
                    .setSmallIcon(R.drawable.ic_tv)
                    .setContentTitle(title).setContentText("On your TV")
                    .setContentIntent(open).setOnlyAlertOnce(true)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()))
                    .build());
        } catch (NumberFormatException ignored) {
            // A damaged line: wait for the next one.
        }
    }

    void stop() {
        running = "";
        main.removeCallbacks(checkVolume);
        volume = null;
        AdbClient old = client;
        client = null;
        // Closing the socket ends the watch thread; do it off the main thread.
        if (old != null) new Thread(old::close).start();
        if (session != null) session.release();
        session = null;
        service.getSystemService(NotificationManager.class).cancel(ID);
    }
}
