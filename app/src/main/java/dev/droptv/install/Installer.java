package dev.droptv.install;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.LongConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/** Synchronous, for use on the same worker as the ADB connection. */
public final class Installer {
    public interface Device {
        String shell(String command) throws IOException;
        void push(InputStream source, String remotePath, LongConsumer onTotalBytesSent) throws IOException;
        /** Runs a command on the TV, feeding it source as input. Returns its output. */
        String stream(String command, InputStream source, long size, LongConsumer onTotalBytesSent)
                throws IOException;
    }

    public interface Progress {
        void update(String stage, long sent, long total);
    }

    private static final Pattern SESSION = Pattern.compile(
            "(?m)^Success: created install session \\[([0-9]{1,10})\\]\\s*$");
    private static final Pattern SUCCESS = Pattern.compile("(?m)^Success(?::[^\\r\\n]*)?\\s*$");

    private Installer() {}

    public static void install(File local, boolean bundle, Device device, Progress progress)
            throws IOException {
        progress.update(bundle ? "Reading APKM" : "Checking APK", 0, -1);
        if (!bundle) {
            try (ZipFile apk = new ZipFile(local)) {
                if (apk.getEntry("AndroidManifest.xml") == null) {
                    throw new IOException("Invalid APK. AndroidManifest.xml is missing.");
                }
            } catch (ZipException e) {
                throw new IOException("Invalid APK. Check that the download is complete.", e);
            }
            Part apk = new Part(local.length(), -1, () -> new FileInputStream(local));
            installParts(Collections.singletonList(apk), device, progress);
            return;
        }

        try (ZipFile archive = new ZipFile(local)) {
            List<Part> parts = new ArrayList<>();
            for (ZipEntry entry : Apkm.select(archive, device)) {
                parts.add(new Part(entry.getSize(), entry.getCrc(), () -> archive.getInputStream(entry)));
            }
            installParts(parts, device, progress);
        } catch (ZipException e) {
            throw new IOException("Can't open this APKM. Use an unencrypted ZIP-format APKM.", e);
        }
    }

    /** An installed app's base APK and all installed splits form one atomic session. */
    public static void installApp(List<File> apks, Device device, Progress progress)
            throws IOException {
        if (apks.isEmpty()) throw new IOException("Missing base APK.");
        List<Part> parts = new ArrayList<>();
        for (File apk : apks) {
            if (!apk.isFile() || !apk.canRead() || apk.length() == 0) {
                throw new IOException("Cannot read this app. Try selecting its APK or APKM instead.");
            }
            parts.add(new Part(apk.length(), -1, () -> new FileInputStream(apk)));
        }
        installParts(parts, device, progress);
    }

    private static void installParts(List<Part> parts, Device device, Progress progress)
            throws IOException {
        long total = 0;
        for (Part part : parts) total += part.size;
        final long bytes = total;
        String result = device.shell("pm install-create -r -S " + bytes).trim();
        Matcher matcher = SESSION.matcher(result);
        if (!matcher.find()) throw failure("start installation", result);
        String id = matcher.group(1);
        boolean committed = false;
        try {
            long sent = 0;
            for (int i = 0; i < parts.size(); i++) {
                Part part = parts.get(i);
                final long offset = sent;
                String stage = parts.size() == 1 ? "Sending APK" :
                        "Sending part " + (i + 1) + " of " + parts.size();
                progress.update(stage, offset, bytes);
                // Only generated names reach the shell. Package Manager reads the split
                // identity from each APK's manifest and verifies the set at commit.
                String name = i == 0 ? "base.apk" : "split_" + i + ".apk";
                String response = part.push(device, "cmd package install-write -S " + part.size
                        + " " + id + " " + name + " -", n -> progress.update(stage, offset + n, bytes));
                requireSuccess("stage part " + (i + 1), response);
                sent += part.size;
            }
            progress.update("Installing on TV", 0, -1);
            requireSuccess("install the app", device.shell("pm install-commit " + id));
            committed = true;
        } finally {
            if (!committed) cleanUp(device, "pm install-abandon " + id);
        }
    }

    private static void cleanUp(Device device, String command) {
        try {
            device.shell(command);
        } catch (IOException ignored) {
            // A lost connection may prevent cleanup. Preserve the initial error.
        }
    }

    private static void requireSuccess(String action, String output) throws IOException {
        if (!SUCCESS.matcher(output.trim()).find()) throw failure(action, output);
    }

    private static IOException failure(String action, String output) {
        String detail = output.trim();
        return new IOException("Couldn't " + action + ". "
                + (detail.isEmpty() ? "No response from Package Manager." : detail));
    }

    private interface Source {
        InputStream open() throws IOException;
    }

    private static final class Part {
        final long size;
        final long crc;
        final Source source;

        Part(long size, long crc, Source source) {
            this.size = size;
            this.crc = crc;
            this.source = source;
        }

        String push(Device device, String command, LongConsumer progress) throws IOException {
            try (InputStream raw = source.open()) {
                if (crc == -1) {
                    return device.stream(command, raw, size, progress);
                }
                // ZipFile doesn't guarantee CRC verification. Limit inflation even for
                // an entry with a falsified uncompressed size in its central directory.
                CheckedInputStream checked = new CheckedInputStream(raw, new CRC32()) {
                    private long remaining = size;

                    @Override public int read(byte[] b, int off, int len) throws IOException {
                        int n = super.read(b, off, (int) Math.min(remaining + 1, len));
                        if (n > remaining || (n == -1 && remaining > 0)) {
                            throw new IOException("Invalid APKM part size.");
                        }
                        if (n > 0) remaining -= n;
                        return n;
                    }

                    @Override public int read() throws IOException {
                        byte[] b = new byte[1];
                        return read(b, 0, 1) == -1 ? -1 : b[0] & 0xff;
                    }
                };
                String response = device.stream(command, checked, size, progress);
                if (checked.getChecksum().getValue() != crc) {
                    throw new IOException("Damaged APKM part. Download the bundle again.");
                }
                return response;
            }
        }
    }
}
