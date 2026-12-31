package dev.droptv.install;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.LongConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class InstallerTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private final Tv tv = new Tv();
    private long transferred;

    private void install(File file, boolean bundle) throws IOException {
        Installer.install(file, bundle, tv, (stage, sent, total) -> {
            if (total > 0) {
                assertTrue(sent >= transferred && sent <= total);
                transferred = sent;
            }
        });
    }

    @Test public void singleApkIsStagedThenCommitted() throws Exception {
        File apk = zip("AndroidManifest.xml", "manifest", "classes.dex", "example");
        install(apk, false);
        assertEquals("pm install-create -r -S " + apk.length(), tv.commands.get(0));
        assertEquals("cmd package install-write -S " + apk.length() + " 42 base.apk -", tv.commands.get(1));
        assertEquals("pm install-commit 42", tv.commands.get(2));
        assertEquals(3, tv.commands.size());
        assertEquals(apk.length(), transferred);
    }

    @Test public void installedAppGroupsBaseAndSplitsInOneSession() throws Exception {
        File base = folder.newFile(), split = folder.newFile();
        Files.write(base.toPath(), "base".getBytes(UTF_8));
        Files.write(split.toPath(), "extra".getBytes(UTF_8));
        Installer.installApp(Arrays.asList(base, split), tv, (stage, sent, total) -> {});
        assertEquals(Arrays.asList("base", "extra"), tv.uploads);
        assertEquals("pm install-create -r -S 9", tv.commands.get(0));
        assertEquals("pm install-commit 42", tv.last());
        assertEquals(4, tv.commands.size());
    }

    @Test public void bundleUsesTvArchitectureAndOverrideDensity() throws Exception {
        File bundle = zip("info.json", "metadata",
                "split_config.armeabi_v7a.apk", "32bit",
                "split_config.arm64_v8a.apk", "64bit",
                "split_config.tvdpi.apk", "small",
                "split_config.xhdpi.apk", "large",
                "split_config.en.apk", "lang",
                "feature; unsafe.apk", "extra",
                "base.apk", "base");
        install(bundle, true);
        assertEquals(Arrays.asList("base", "lang", "extra", "64bit", "large"), tv.uploads);
        assertEquals(23, transferred);
        assertTrue(tv.commands.contains("pm install-create -r -S 23"));
        assertEquals("pm install-commit 42", tv.last());
        for (String command : tv.commands) assertFalse(command.contains("unsafe"));
    }

    @Test public void featureAndBaseShareTheSameAbi() throws Exception {
        install(zip("base.apk", "base",
                "split_config.arm64_v8a.apk", "64bit",
                "split_config.armeabi_v7a.apk", "32bit",
                "split_media.config.armeabi_v7a.apk", "media32"), true);
        assertEquals(Arrays.asList("base", "32bit", "media32"), tv.uploads);
    }

    @Test public void incompatibleCpuIsRejectedBeforeCreatingASession() throws Exception {
        File bundle = zip("base.apk", "base", "split_config.x86_64.apk", "x86");
        IOException error = assertThrows(IOException.class, () -> install(bundle, true));
        assertTrue(error.getMessage().contains("CPU"));
        assertEquals(Arrays.asList("getprop ro.product.cpu.abilist"), tv.commands);
    }

    @Test public void rejectsMalformedInputBeforeContactingTv() throws Exception {
        File missing = zip("config.en.apk", "lang");
        File duplicate = zip("base.apk", "main", "other/BASE.APK", "second");
        File invalidPath = zip("other/../base.apk", "main");
        File bad = folder.newFile();
        assertThrows(IOException.class, () -> install(missing, false));
        assertThrows(IOException.class, () -> install(missing, true));
        assertThrows(IOException.class, () -> install(duplicate, true));
        assertThrows(IOException.class, () -> install(invalidPath, true));
        assertThrows(IOException.class, () -> install(bad, true));
        assertTrue(tv.commands.isEmpty());
    }

    @Test public void corruptPartIsNeverCommitted() throws Exception {
        File bundle = zip("base.apk", "main");
        byte[] data = Files.readAllBytes(bundle.toPath());
        for (int i = 0; i <= data.length - 46; i++) {
            if (data[i] == 'P' && data[i + 1] == 'K' && data[i + 2] == 1 && data[i + 3] == 2) {
                data[i + 16] ^= 1; // central directory CRC
                break;
            }
        }
        Files.write(bundle.toPath(), data);
        assertThrows(IOException.class, () -> install(bundle, true));
        assertFalse(tv.commands.contains("pm install-commit 42"));
        assertEquals("pm install-abandon 42", tv.last());
    }

    @Test public void invalidSessionIdNeverEntersACommand() throws Exception {
        tv.create = "Success: created install session [42; extra]";
        assertThrows(IOException.class, () -> install(zip("base.apk", "main"), true));
        assertEquals(1, tv.commands.size());
        assertTrue(tv.uploads.isEmpty());
    }

    @Test public void failedWriteCleansUpAndNeverCommits() throws Exception {
        tv.write = "Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]";
        IOException error = assertThrows(IOException.class,
                () -> install(zip("base.apk", "main", "config.en.apk", "lang"), true));
        assertTrue(error.getMessage().contains("INSUFFICIENT_STORAGE"));
        assertEquals(1, tv.uploads.size());
        assertEquals(3, tv.commands.size());
        assertEquals("pm install-abandon 42", tv.last());
        assertFalse(tv.commands.contains("pm install-commit 42"));
    }

    @Test public void interruptedStreamStillAbandonsSession() throws Exception {
        tv.failStream = true;
        IOException error = assertThrows(IOException.class, () -> install(zip("base.apk", "main"), true));
        assertEquals("Transfer interrupted", error.getMessage());
        assertEquals(3, tv.commands.size());
        assertEquals("pm install-abandon 42", tv.last());
    }

    @Test public void failedCommitReturnsPackageManagerError() throws Exception {
        tv.commit = "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]";
        IOException error = assertThrows(IOException.class, () -> install(zip("base.apk", "main"), true));
        assertTrue(error.getMessage().contains("UPDATE_INCOMPATIBLE"));
        assertEquals("pm install-abandon 42", tv.last());
    }

    private File zip(String... pairs) throws IOException {
        File file = folder.newFile();
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(file))) {
            for (int i = 0; i < pairs.length; i += 2) {
                out.putNextEntry(new ZipEntry(pairs[i]));
                out.write(pairs[i + 1].getBytes(UTF_8));
                out.closeEntry();
            }
        }
        return file;
    }

    private static final class Tv implements Installer.Device {
        final List<String> commands = new ArrayList<>();
        final List<String> uploads = new ArrayList<>();
        String create = "Success: created install session [42]\r\n";
        String write = "Success: streamed part\r\n";
        String commit = "Success\n";
        boolean failStream;

        String last() { return commands.get(commands.size() - 1); }

        @Override public String shell(String command) {
            commands.add(command);
            if (command.equals("getprop ro.product.cpu.abilist")) return "arm64-v8a,armeabi-v7a\n";
            if (command.equals("wm density")) return "Physical density: 213\r\nOverride density: 320\r\n";
            if (command.startsWith("pm install-create ")) return create;
            if (command.equals("pm install-commit 42")) return commit;
            if (command.equals("pm install-abandon 42")) return "Success";
            throw new AssertionError(command);
        }

        @Override public void push(InputStream source, String path, LongConsumer onBytes) {
            throw new AssertionError("Installing must not push a temporary file");
        }

        @Override public String stream(String command, InputStream source, long size,
                LongConsumer onBytes) throws IOException {
            commands.add(command);
            assertTrue(command.matches(
                    "cmd package install-write -S " + size + " 42 (base|split_[0-9]+)\\.apk -"));
            if (failStream) throw new IOException("Transfer interrupted");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] bytes = new byte[3];
            int n;
            while ((n = source.read(bytes)) != -1) {
                out.write(bytes, 0, n);
                onBytes.accept(out.size());
            }
            assertEquals(size, out.size());
            uploads.add(out.toString("UTF-8"));
            return write;
        }
    }
}
