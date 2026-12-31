package dev.droptv;

import android.app.Application;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import org.robolectric.shadows.ShadowAlertDialog;
import org.json.JSONObject;
import org.json.JSONArray;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w390dp-h820dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MainActivityTest {
    private ActivityController<MainActivity> activity;
    private ServiceController<TransferService> service;
    private MainActivity screen;

    @Before public void showScreen() {
        Application app = RuntimeEnvironment.getApplication();
        Updates.preferences(app).edit().clear().putBoolean("auto", false).commit();
        service = Robolectric.buildService(TransferService.class).create();
        shadowOf(app).setComponentNameAndServiceForBindService(
                new ComponentName(app, TransferService.class), service.get().onBind(new Intent()));
        activity = Robolectric.buildActivity(MainActivity.class).setup();
        screen = activity.get();
        idle();
    }

    @After public void close() {
        if (activity != null) activity.pause().stop().destroy();
        if (service != null) service.destroy();
        TransferService.LOG.clear();
    }

    @Test public void homeValidatesIpAndPassesAddressToService() throws Exception {
        capture("home");
        // Robolectric queues the initial service binding alongside start requests.
        shadowOf(screen).clearStartedServices();
        EditText ip = screen.findViewById(R.id.ip);
        EditText port = screen.findViewById(R.id.port);
        assertEquals("5555", port.getText().toString());
        screen.findViewById(R.id.connect).performClick();
        assertTrue(text(R.id.result).contains("IP address"));
        ip.setText("192.168.1.56");
        screen.findViewById(R.id.connect).performClick();
        Intent request = shadowOf(screen).getNextStartedService();
        assertNotNull(request);
        assertEquals(TransferService.CONNECT, request.getAction());
        assertEquals("192.168.1.56", request.getStringExtra("ip"));
    }

    @Test public void commandsCanBeCopiedAndExported() throws Exception {
        screen.findViewById(R.id.logs_tab).performClick();
        idle();
        assertTrue(screen.findViewById(R.id.empty).isShown());
        assertFalse(screen.findViewById(R.id.copy).isEnabled());
        TransferService.LOG.add("$ adb connect 192.168.1.56:5555");
        TransferService.LOG.add("Waiting for approval on the TV");
        TransferService.LOG.add("$ adb shell getprop ro.product.model");
        TransferService.LOG.add("Living room TV");
        TransferService.LOG.add("Connected to Living room TV at 192.168.1.56:5555");
        service.get().listener.run();
        idle();
        assertTrue(text(R.id.log_text).contains("adb connect"));
        screen.findViewById(R.id.copy).performClick();
        assertEquals(TransferService.LOG.snapshot(), screen.getSystemService(ClipboardManager.class)
                .getPrimaryClip().getItemAt(0).getText().toString());
        capture("logs");
        screen.findViewById(R.id.export).performClick();
        Intent intent = shadowOf(screen).getNextStartedActivityForResult().intent;
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.getAction());
        assertEquals("text/plain", intent.getType());
        Uri uri = Uri.parse("content://local.test/logs.txt");
        CountDownLatch closed = new CountDownLatch(1);
        ByteArrayOutputStream sink = new ByteArrayOutputStream() {
            @Override public void close() { closed.countDown(); }
        };
        shadowOf(screen.getContentResolver()).registerOutputStream(uri, sink);
        screen.onActivityResult(LogPanel.EXPORT, android.app.Activity.RESULT_OK, new Intent().setData(uri));
        assertTrue(closed.await(3, TimeUnit.SECONDS));
        assertEquals(TransferService.LOG.snapshot(), sink.toString("UTF-8"));
        screen.findViewById(R.id.home_tab).performClick();
        assertTrue(screen.findViewById(R.id.home).isShown());
    }

    @Test public void foregroundWorkerReportsFailureAndRestoresControls() throws Exception {
        TransferService relay = service.get();
        Intent request = new Intent(screen, TransferService.class).setAction(TransferService.CONNECT)
                .putExtra("ip", "invalid").putExtra("port", "5555");
        relay.onStartCommand(request, 0, 1);
        assertTrue(relay.busy());
        assertEquals("Cancel", text(R.id.connect));
        assertFalse(screen.findViewById(R.id.send).isEnabled());
        for (int i = 0; relay.busy() && i < 100; i++) {
            Thread.sleep(10);
            shadowOf(Looper.getMainLooper()).idle();
        }
        assertFalse(relay.busy());
        assertTrue(relay.error);
        assertTrue(TransferService.LOG.snapshot().contains("IP address"));
        assertEquals("Connect", text(R.id.connect));
        assertTrue(screen.findViewById(R.id.send).isEnabled());
    }

    @Test public void connectedActionsOpenTheRightPickers() throws Exception {
        TransferService relay = service.get();
        relay.address = "192.168.1.56:5555";
        relay.model = "Living room TV";
        relay.listener.run();
        idle();
        capture("connected");
        assertEquals(View.GONE, screen.findViewById(R.id.fields).getVisibility());
        screen.findViewById(R.id.send).performClick();
        Intent files = shadowOf(screen).getNextStartedActivityForResult().intent;
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, files.getAction());
        assertTrue(files.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false));
        screen.findViewById(R.id.install).performClick();
        chooseSource(1);
        Intent app = shadowOf(screen).getNextStartedActivityForResult().intent;
        assertTrue(app.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false));
        screen.findViewById(R.id.connect).performClick();
        assertFalse(relay.connected());
    }

    private void chooseSource(int position) {
        AlertDialog source = ShadowAlertDialog.getLatestAlertDialog();
        source.getListView().performItemClick(null, position, position);
        idle();
    }

    private AlertDialog review() throws Exception {
        for (int i = 0; i < 150; i++) {
            idle();
            AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
            if (dialog != null && dialog.isShowing() && (dialog.getListView() != null || dialog.findViewById(android.R.id.list) != null)) return dialog;
            Thread.sleep(10);
        }
        throw new AssertionError("Selection did not load");
    }

    @Test public void fileAndApkSelectionsWaitForSendAndPreserveOrder() throws Exception {
        service.get().model = "TV";
        service.get().listener.run();
        for (int request : new int[]{101, 102}) {
            shadowOf(screen).clearStartedServices();
            Uri first = Uri.parse("content://test/one.apk");
            Uri second = Uri.parse("content://test/two.apk");
            ClipData items = ClipData.newRawUri("files", first);
            items.addItem(new ClipData.Item(second));
            items.addItem(new ClipData.Item(first));
            Intent data = new Intent();
            data.setClipData(items);
            screen.onActivityResult(request, android.app.Activity.RESULT_OK, data);
            AlertDialog dialog = review();
            assertNull(shadowOf(screen).getNextStartedService());
            assertEquals("Send (2)", dialog.getButton(-1).getText().toString());
            dialog.getButton(-1).performClick();
            idle();
            Intent task = shadowOf(screen).getNextStartedService();
            assertEquals(request == 101 ? "send" : "install", task.getAction());
            assertEquals(2, task.getClipData().getItemCount());
            assertEquals(first, task.getClipData().getItemAt(0).getUri());
            assertEquals(second, task.getClipData().getItemAt(1).getUri());
            assertTrue((task.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        }
    }

    @Test public void phoneAppsAreOptInAndSendOnlySelectedPackages() throws Exception {
        service.get().model = "TV";
        service.get().listener.run();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (String name : new String[]{"org.test.beta", "org.test.alpha", "org.test.gamma"}) {
            ResolveInfo r = new ResolveInfo();
            r.activityInfo = new ActivityInfo();
            r.activityInfo.name = name + ".Main";
            r.activityInfo.packageName = name;
            r.activityInfo.applicationInfo = new ApplicationInfo();
            r.activityInfo.applicationInfo.packageName = name;
            r.activityInfo.applicationInfo.nonLocalizedLabel = name;
            shadowOf(screen.getPackageManager()).addResolveInfoForIntent(launcher, r);
        }
        shadowOf(screen).clearStartedServices();
        screen.findViewById(R.id.install).performClick();
        chooseSource(0);
        AlertDialog dialog = review();
        assertFalse(dialog.getButton(-1).isEnabled());
        for (int i = 0; i < ((android.widget.AdapterView<?>) dialog.findViewById(android.R.id.list)).getCount(); i++) {
            String name = ((android.widget.AdapterView<?>) dialog.findViewById(android.R.id.list)).getItemAtPosition(i).toString();
            if (name.contains("org.test.alpha") || name.contains("org.test.gamma")) {
                ((android.widget.AdapterView<?>) dialog.findViewById(android.R.id.list)).performItemClick(null, i, i);
            }
        }
        assertEquals("Send (2)", dialog.getButton(-1).getText().toString());
        assertNull(shadowOf(screen).getNextStartedService());
        dialog.getButton(-1).performClick();
        idle();
        Intent task = shadowOf(screen).getNextStartedService();
        assertEquals("apps", task.getAction());
        assertArrayEquals(new String[]{"org.test.alpha", "org.test.gamma"},
                task.getStringArrayExtra("apps"));
    }

    @Test public void updateNeedsNewerStableVersionAndMatchingApk() throws Exception {
        JSONObject release = new JSONObject().put("tag_name", "v1.10.0")
                .put("assets", new JSONArray());
        assertNull(Release.parse(release, "1.9.0"));
        release.getJSONArray("assets").put(new JSONObject().put("name", "DropTV-v1.10.0.apk")
                .put("state", "uploaded").put("size", 10).put("digest", "sha256:" + SHA));
        assertEquals("v1.10.0", Release.parse(release, "1.9.0").tag);
        assertNull(Release.parse(release, "1.10.0"));
        assertNull(Release.parse(release, "2.0.0"));
        assertNull(Release.parse(release.put("prerelease", true), "1.1.0"));
    }

    private static final String SHA = "c5b70c76ed8daa2243bd7a7dff2dda6f9c41f5c00a21c389c02f28d38eebaacf";

    @Test public void slowPickerKeepsUrisAndTvEvenIfServiceHasLostItsConnection() throws Exception {
        TransferService relay = service.get();
        relay.model = "Den";
        relay.address = "192.168.3.41:5555";
        relay.listener.run();
        screen.findViewById(R.id.install).performClick();
        chooseSource(1);
        int request = shadowOf(screen).getNextStartedActivityForResult().requestCode;
        relay.model = relay.address = "";
        relay.listener.run();
        shadowOf(screen).clearStartedServices();
        Uri selected = Uri.parse("content://test/new.apk");
        screen.onActivityResult(request, android.app.Activity.RESULT_OK, new Intent().setData(selected));
        review().getButton(-1).performClick();
        idle();
        Intent task = shadowOf(screen).getNextStartedService();
        assertEquals("Den", task.getStringExtra("targetModel"));
        assertEquals("192.168.3.41:5555", task.getStringExtra("targetAddress"));
        assertEquals(selected, task.getClipData().getItemAt(0).getUri());
        relay.retry = task;
        relay.listener.run();
        screen.findViewById(R.id.retry).performClick();
        assertEquals(selected, shadowOf(screen).getNextStartedService().getClipData().getItemAt(0).getUri());
    }

    @Test public void updateRejectsBadDigestSizeAndUnexpectedSignatures() throws Exception {
        android.content.pm.Signature a = new android.content.pm.Signature("abcd");
        android.content.pm.Signature b = new android.content.pm.Signature("1234");
        android.content.pm.Signature[] mine = {a};
        assertTrue(Release.sameSigner(mine, mine));
        assertFalse(Release.sameSigner(mine, new android.content.pm.Signature[]{b}));
        assertFalse(Release.sameSigner(mine, new android.content.pm.Signature[]{a,b}));
        assertFalse(Release.sameSigner(mine, null));
        assertThrows(IllegalArgumentException.class, () -> new Release("v3.0.0", "x", 10));
        assertThrows(IllegalArgumentException.class, () -> new Release("v3.0.0", SHA, Release.MAX + 1));
        assertThrows(IllegalArgumentException.class, () -> new Release("v3.0.0/other", SHA, 10));
        Release newer = new Release("v3.0.0", SHA, 4);
        assertEquals("https://github.com/tanishdt/DropTV/releases/download/v3.0.0/DropTV-v3.0.0.apk",
                newer.download().toString());
        assertThrows(java.io.IOException.class, () -> newer.verify(screen, new java.io.ByteArrayInputStream(new byte[4])));
        assertFalse(new File(screen.getCacheDir(), "updates/DropTV.apk").exists());
    }

    @Test public void automaticPromptWaitsForIdleAndRespectsLater() throws Exception {
        android.content.SharedPreferences prefs = Updates.preferences(screen);
        Updates.remember(prefs, new Release("v1.10.0", SHA, 4));
        prefs.edit().putBoolean("auto", true).commit();
        activity.windowFocusChanged(false);
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);
        assertNull(ShadowAlertDialog.getLatestAlertDialog());
        activity.windowFocusChanged(true);
        shadowOf(Looper.getMainLooper()).idleFor(3, TimeUnit.SECONDS);
        AlertDialog offer = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(offer);
        assertTrue(offer.isShowing());
        assertEquals("Update", offer.getButton(-1).getText().toString());
        capture("update", offer.getWindow().getDecorView());
        offer.getButton(-2).performClick();
        idle();
        assertEquals("v1.10.0", prefs.getString("later", ""));
        assertTrue(prefs.getLong("until", 0) > System.currentTimeMillis());
        assertFalse(prefs.contains("download"));
        activity.pause().resume().windowFocusChanged(true);
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);
        AlertDialog last = ShadowAlertDialog.getLatestAlertDialog();
        assertTrue(last == null || !last.isShowing());
    }

    @Test public void aboutLinksCreatorAndControlsAutomaticChecks() throws Exception {
        screen.findViewById(R.id.about).performClick();
        idle();
        AlertDialog about = ShadowAlertDialog.getLatestAlertDialog();
        capture("about", about.getWindow().getDecorView());
        TextView creator = about.findViewById(R.id.creator);
        assertEquals("Created by @tanish7v", creator.getText().toString());
        creator.performClick();
        assertEquals("https://tanish.digital/", shadowOf(screen).getNextStartedActivity().getDataString());
        about.findViewById(R.id.auto_check).performClick();
        assertTrue(Updates.preferences(screen).getBoolean("auto", false));
        about.findViewById(R.id.auto_check).performClick();
        assertFalse(Updates.preferences(screen).getBoolean("auto", true));
        about.dismiss();
    }

    @Test public void themedSource() throws Exception { captureSource("install"); }

    @Test @Config(qualifiers = "w320dp-h620dp-night-xhdpi")
    public void themedSourceNight() throws Exception { captureSource("install-night"); }

    private void captureSource(String name) throws Exception {
        AlertDialog source = Dialogs.source(screen, i -> {});
        idle();
        assertEquals(2, source.getListView().getCount());
        assertEquals(screen.getColor(R.color.ink),
                ((TextView) source.findViewById(R.id.dialog_title)).getCurrentTextColor());
        capture(name, source.getWindow().getDecorView());
        source.dismiss();
    }

    @Test @Config(qualifiers = "w320dp-h620dp-night-xhdpi")
    public void smallScreen() throws Exception {
        capture("compact");
        screen.findViewById(R.id.install).performClick();
        assertTrue(text(R.id.result).contains("Connect"));
        assertTrue(screen.findViewById(R.id.ip).hasFocus());
    }

    private void idle() {
        shadowOf(Looper.getMainLooper()).idleFor(350, TimeUnit.MILLISECONDS);
    }

    private String text(int id) {
        return ((TextView) screen.findViewById(id)).getText().toString();
    }

    private void capture(String name) throws Exception {
        capture(name, screen.findViewById(R.id.root));
    }

    private void capture(String name, View view) throws Exception {
        String directory = System.getProperty("droptv.screenshots");
        if (directory == null) return;
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(screen.getColor(R.color.canvas));
        view.draw(canvas);
        try (FileOutputStream file = new FileOutputStream(new File(directory, name + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, file);
        }
        bitmap.recycle();
    }
}
