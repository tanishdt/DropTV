package dev.droptv.files;

import dev.droptv.install.Installer;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Scanner;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public class FileSenderTest {
    @Rule public TemporaryFolder downloads = new TemporaryFolder();

    @Test public void normalizesUntrustedNamesAndPreservesExtensions() {
        assertEquals("file", FileSender.safeName(null));
        assertEquals("file", FileSender.safeName(" .. "));
        assertEquals("_dir_foo_.txt", FileSender.safeName("../dir\\foo\n.txt"));
        assertEquals("movie.txt", FileSender.safeName("movie\u202E.txt. "));
        String longName = String.join("", java.util.Collections.nCopies(100, "🎥")) + ".mkv";
        String shortName = FileSender.safeName(longName);
        assertTrue(shortName.getBytes(StandardCharsets.UTF_8).length <= 249);
        assertTrue(shortName.endsWith(".mkv"));
        assertFalse(shortName.contains("\uFFFD"));
    }

    @Test public void shellTreatsDisplayNameAsDataAndKeepsExistingFiles() throws IOException {
        Installer.Device device = localShell();
        String base = "-父's $(touch unexpected) & echo $PATH";
        String name = base + ".txt";
        File old = downloads.newFile(name);
        downloads.newFolder(base + " (1).txt");
        AtomicLong progress = new AtomicLong();
        byte[] data = {1, 2, 3};
        String saved = FileSender.send(device, new ByteArrayInputStream(data), name,
                data.length, progress::set);
        assertEquals(data.length, progress.get());
        assertEquals(base + " (2).txt", saved);
        assertArrayEquals(data, Files.readAllBytes(new File(downloads.getRoot(), saved).toPath()));
        assertEquals(0, old.length());
        assertEquals(3, downloads.getRoot().list().length);
    }

    @Test public void unknownSizeAndEmptyDocumentsAreAllowed() throws IOException {
        String saved = FileSender.send(localShell(), new ByteArrayInputStream(new byte[0]),
                "notes", -1, ignored -> {});
        assertEquals("notes", saved);
        assertTrue(new File(downloads.getRoot(), saved).isFile());
    }

    @Test public void truncatedTransferLeavesNoPartialFile() {
        Installer.Device device = localShell();
        IOException failure = assertThrows(IOException.class, () -> FileSender.send(device,
                new ByteArrayInputStream(new byte[1]), "notes", 2, ignored -> {}));
        assertTrue(failure.getMessage().contains("size"));
        assertEquals(0, downloads.getRoot().list().length);
    }

    // Execute the generated commands against a temporary Downloads directory on Linux.
    private Installer.Device localShell() {
        assumeTrue(System.getProperty("os.name").equals("Linux"));
        return new Installer.Device() {
            @Override public String shell(String command) throws IOException {
                ProcessBuilder builder = new ProcessBuilder("sh", "-c",
                        command.replace("/sdcard/Download", "\"$TV_DOWNLOAD\""));
                builder.environment().put("TV_DOWNLOAD", downloads.getRoot().getAbsolutePath());
                Process shell = builder.directory(downloads.getRoot()).redirectErrorStream(true).start();
                try (Scanner reader = new Scanner(shell.getInputStream(), "UTF-8").useDelimiter("\\A")) {
                    return reader.hasNext() ? reader.next() : "";
                }
            }

            @Override public String stream(String command, InputStream input, long size,
                    LongConsumer progress) {
                throw new UnsupportedOperationException();
            }

            @Override public void push(InputStream input, String path, LongConsumer progress)
                    throws IOException {
                assertTrue(path.startsWith("/sdcard/Download/.droptv-"));
                File temp = new File(downloads.getRoot(), new File(path).getName());
                progress.accept(Files.copy(input, temp.toPath()));
            }
        };
    }
}
