package dev.droptv.adb;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.function.LongConsumer;

/**
 * Single-connection classic TCP ADB client. Operations are blocking and serialized.
 * Call close() from another thread to cancel a pending network operation.
 */
public final class AdbClient implements Closeable {
    private static final int CNXN = tag("CNXN"), AUTH = tag("AUTH"), STLS = tag("STLS");
    private static final int OPEN = tag("OPEN"), CLSE = tag("CLSE"), WRTE = tag("WRTE"), OKAY = tag("OKAY");
    private static final int SEND = tag("SEND"), DATA = tag("DATA"), DONE = tag("DONE"), FAIL = tag("FAIL");
    private static final int TOKEN = 1, SIGNATURE = 2, PUBLIC_KEY = 3;
    private static final int VERSION = 0x01000001; // Skip checksums if supported by both peers.
    private static final int MAX_PACKET = 256 * 1024;
    private static final int MAX_DATA = 64 * 1024;
    private static final byte[] EMPTY = new byte[0];

    private final KeyPair keys;
    private final Socket socket = new Socket();
    private final ByteBuffer header = buffer(24);
    private DataInputStream in;
    private OutputStream out;
    private boolean checksums = true;
    private int payloadLimit;
    private int streamId;

    public AdbClient(KeyPair keys) {
        this.keys = keys;
    }

    public synchronized void connect(String ipv4, int port, Runnable awaitingApproval) throws IOException {
        boolean approved = false;
        boolean prompted = false;
        try {
            socket.connect(new InetSocketAddress(ipv4, port), 8_000);
            socket.setTcpNoDelay(true);
            socket.setKeepAlive(true);
            socket.setSoTimeout(12_000);
            in = new DataInputStream(socket.getInputStream());
            out = socket.getOutputStream();
            send(CNXN, VERSION, MAX_PACKET, terminated("host::"));

            boolean signed = false;
            while (true) {
                Packet packet = receive();
                if (packet.type == STLS) {
                    throw new IOException("This port requires wireless pairing. Use the TV's classic TCP ADB port.");
                }
                if (packet.type == CNXN) {
                    if (packet.first < 0x01000000 || packet.second < 4096) {
                        throw new IOException("Unsupported ADB protocol on this port.");
                    }
                    checksums = packet.first < VERSION;
                    payloadLimit = Math.min(packet.second, MAX_PACKET);
                    approved = true;
                    return;
                }
                if (packet.type != AUTH || packet.first != TOKEN || packet.data.length != 20) {
                    throw new IOException("Unexpected ADB handshake. Check the TV's debugging port.");
                }
                if (!signed) {
                    send(AUTH, SIGNATURE, 0, AdbAuth.sign(keys, packet.data));
                    signed = true;
                } else if (!prompted) {
                    send(AUTH, PUBLIC_KEY, 0, AdbAuth.publicKey(keys));
                    socket.setSoTimeout(90_000);
                    prompted = true;
                    awaitingApproval.run();
                } else {
                    throw new IOException("The TV did not authorize this phone.");
                }
            }
        } catch (GeneralSecurityException e) {
            throw new IOException("Could not use the phone's ADB key.", e);
        } catch (SocketTimeoutException e) {
            throw new IOException(prompted ? "Approval timed out. Accept the debugging prompt on the TV."
                    : "TV did not respond. Check Wi-Fi, IP address and ADB port.", e);
        } finally {
            if (!approved) close();
        }
    }

    /** Returns the merged output of the TV's shell. Callers check Package Manager's result. */
    public synchronized String shell(String command) throws IOException {
        return shell(command, 120_000);
    }

    /** Bound stale socket detection without shortening installs or approval prompts. */
    public synchronized String probeModel() throws IOException {
        return shell("getprop ro.product.model", 4_000);
    }

    private String shell(String command, int timeout) throws IOException {
        socket.setSoTimeout(timeout);
        try (Stream stream = new Stream("shell:" + command)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            while (true) {
                Packet packet = stream.next();
                if (packet.type == CLSE) return new String(output.toByteArray(), StandardCharsets.UTF_8);
                if (packet.type != WRTE || output.size() + packet.data.length > MAX_PACKET) {
                    throw new IOException("Unexpected or oversized ADB shell response.");
                }
                output.write(packet.data);
            }
        }
    }

    /** Feeds exactly size bytes to a command's input and returns what it prints. */
    public synchronized String exec(String command, InputStream source, long size,
            LongConsumer onTotalBytesSent) throws IOException {
        socket.setSoTimeout(120_000);
        try (Stream stream = new Stream("exec:" + command)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] chunk = new byte[Math.min(MAX_DATA, payloadLimit)];
            long total = 0;
            boolean closed = false;
            int count;
            while (!closed && (count = source.read(chunk)) != -1) {
                if (count == 0) throw new IOException("File provider stopped supplying data.");
                send(WRTE, stream.local, stream.remote, chunk, count);
                while (true) {
                    Packet packet = stream.next();
                    if (packet.type == OKAY) break;
                    if (packet.type == CLSE) {
                        closed = true;
                        break;
                    }
                    collect(output, packet);
                }
                onTotalBytesSent.accept(total += count);
            }
            if (!closed && total != size) throw new IOException("The file changed while sending.");
            while (!closed) {
                Packet packet = stream.next();
                if (packet.type == CLSE) closed = true;
                else if (packet.type != OKAY) collect(output, packet);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void collect(ByteArrayOutputStream output, Packet packet) throws IOException {
        if (packet.type != WRTE || output.size() + packet.data.length > MAX_PACKET) {
            throw new IOException("Unexpected or oversized ADB response.");
        }
        output.write(packet.data);
    }

    /** A command left running, fed one line at a time. */
    public interface Input {
        void write(String line) throws IOException;
    }

    /** Starts a command, waits until it prints "ready", and keeps its input open. */
    public synchronized Input start(String command) throws IOException {
        socket.setSoTimeout(15_000);
        Stream stream = new Stream("exec:" + command);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        while (!new String(output.toByteArray(), StandardCharsets.UTF_8).contains("ready")) {
            Packet packet = stream.next();
            if (packet.type == CLSE) {
                throw new IOException(new String(output.toByteArray(), StandardCharsets.UTF_8));
            }
            if (packet.type == WRTE) collect(output, packet);
        }
        return line -> {
            synchronized (AdbClient.this) {
                socket.setSoTimeout(3_000);
                byte[] data = (line + "\n").getBytes(StandardCharsets.UTF_8);
                send(WRTE, stream.local, stream.remote, data, data.length);
                while (true) {
                    Packet packet = stream.next();
                    if (packet.type == OKAY) return;
                    if (packet.type == CLSE) throw new IOException("The TV helper stopped.");
                }
            }
        };
    }

    /** Passes each printed line to the listener until the command or connection ends. */
    public synchronized void watch(String command, java.util.function.Consumer<String> listener)
            throws IOException {
        socket.setSoTimeout(30_000);
        try (Stream stream = new Stream("exec:" + command)) {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            while (true) {
                Packet packet = stream.next();
                if (packet.type == CLSE) return;
                if (packet.type != WRTE) continue;
                for (byte b : packet.data) {
                    if (b != '\n') {
                        if (line.size() < 4096) line.write(b);
                        continue;
                    }
                    listener.accept(new String(line.toByteArray(), StandardCharsets.UTF_8));
                    line.reset();
                }
            }
        }
    }

    /** Copies a command's raw output; returns the byte count. */
    public synchronized long download(String command, java.io.OutputStream out) throws IOException {
        socket.setSoTimeout(120_000);
        try (Stream stream = new Stream("exec:" + command)) {
            long total = 0;
            while (true) {
                Packet packet = stream.next();
                if (packet.type == CLSE) return total;
                if (packet.type != WRTE) continue;
                out.write(packet.data);
                total += packet.data.length;
            }
        }
    }

    /** Streams SYNC v1 data with backpressure. The caller retains ownership of source. */
    public synchronized void push(InputStream source, String remotePath, LongConsumer onTotalBytesSent)
            throws IOException {
        byte[] name = (remotePath + ",33188").getBytes(StandardCharsets.UTF_8); // regular file, 0644
        if (remotePath.indexOf('\0') >= 0 || name.length > 1024) {
            throw new IOException("Invalid or too long TV file path.");
        }
        socket.setSoTimeout(45_000);
        try (Stream stream = new Stream("sync:")) {
            byte[] request = buffer(8 + name.length).putInt(SEND).putInt(name.length).put(name).array();
            stream.writeSync(request, request.length);

            ByteBuffer chunk = buffer(Math.min(MAX_DATA + 8, payloadLimit));
            chunk.putInt(DATA);
            long total = 0;
            int count;
            while ((count = source.read(chunk.array(), 8, chunk.capacity() - 8)) != -1) {
                if (count == 0) throw new IOException("File provider stopped supplying data.");
                chunk.putInt(4, count);
                stream.writeSync(chunk.array(), count + 8);
                onTotalBytesSent.accept(total += count);
            }
            byte[] done = buffer(8).putInt(DONE).putInt((int) (System.currentTimeMillis() / 1000)).array();
            send(WRTE, stream.local, stream.remote, done);
            stream.checkSyncResult(stream.next());
        }
    }

    /** The legacy protocol uses separate local/remote IDs and one outstanding write per stream. */
    private final class Stream implements Closeable {
        final int local;
        final int remote;

        Stream(String service) throws IOException {
            byte[] request = terminated(service);
            if (payloadLimit == 0 || socket.isClosed()) throw new IOException("TV is disconnected.");
            if (request.length > payloadLimit) throw new IOException("ADB request is too long.");
            local = ++streamId;
            send(OPEN, local, 0, request);
            Packet result = receiveFor(local);
            if (result.type != OKAY || result.first == 0) throw new IOException("TV refused the ADB service.");
            remote = result.first;
        }

        Packet next() throws IOException {
            Packet packet = receiveFor(local);
            if (packet.first != remote && !(packet.type == CLSE && packet.first == 0)) {
                throw new IOException("Unexpected TV stream ID.");
            }
            if (packet.type == WRTE) send(OKAY, local, remote, EMPTY);
            return packet;
        }

        void writeSync(byte[] bytes, int count) throws IOException {
            send(WRTE, local, remote, bytes, count);
            Packet ack = next();
            if (ack.type == OKAY) return;
            // adbd can report a destination or disk error before the final DONE.
            checkSyncResult(ack);
            throw new IOException("TV finished the transfer early.");
        }

        void checkSyncResult(Packet packet) throws IOException {
            // The ADB write acknowledgement and the inner SYNC result may arrive in either order.
            // SYNC status header and message can also span multiple ADB packets.
            ByteBuffer status = buffer(MAX_DATA + 8);
            while (true) {
                if (packet.type == WRTE && packet.data.length <= status.remaining()) {
                    status.put(packet.data);
                    if (status.position() >= 8) {
                        int code = status.getInt(0);
                        int size = status.getInt(4);
                        if (code == OKAY && size == 0) return;
                        if (code != FAIL || size < 0 || size > MAX_DATA) {
                            throw new IOException("Malformed TV file transfer result.");
                        }
                        if (status.position() >= 8 + size) {
                            throw new IOException("TV file transfer failed: "
                                    + new String(status.array(), 8, size, StandardCharsets.UTF_8));
                        }
                    }
                } else if (packet.type != OKAY) {
                    throw new IOException("TV closed the transfer before confirming the file.");
                }
                packet = next();
            }
        }

        @Override public void close() throws IOException {
            if (!socket.isClosed()) send(CLSE, local, remote, EMPTY);
        }
    }

    private Packet receiveFor(int local) throws IOException {
        while (true) {
            Packet packet = receive();
            if (packet.second == local) return packet;
            // A final ACK or close for a recently closed stream can race with the next OPEN.
            if (packet.second <= 0 || packet.second >= local ||
                    (packet.type != CLSE && packet.type != OKAY && packet.type != WRTE)) {
                throw new IOException("Unexpected ADB stream response.");
            }
        }
    }

    private void send(int type, int first, int second, byte[] data) throws IOException {
        send(type, first, second, data, data.length);
    }

    private void send(int type, int first, int second, byte[] data, int count) throws IOException {
        header.clear();
        header.putInt(type).putInt(first).putInt(second).putInt(count);
        header.putInt(checksums ? checksum(data, count) : 0).putInt(~type);
        try {
            out.write(header.array());
            if (count > 0) out.write(data, 0, count);
        } catch (IOException e) {
            close();
            throw e;
        }
    }

    private Packet receive() throws IOException {
        try {
            in.readFully(header.array());
            header.rewind();
            int type = header.getInt();
            int first = header.getInt();
            int second = header.getInt();
            int size = header.getInt();
            int sum = header.getInt();
            if (header.getInt() != ~type || size < 0 || size > MAX_PACKET) {
                throw new IOException("Invalid ADB packet. Check the TV's debugging port.");
            }
            byte[] data = size == 0 ? EMPTY : new byte[size];
            in.readFully(data);
            // Before CNXN a modern daemon may already be sending checksum-free packets.
            if (checksums && (payloadLimit != 0 || sum != 0) && sum != checksum(data, size)) {
                throw new IOException("ADB packet checksum mismatch.");
            }
            return new Packet(type, first, second, data);
        } catch (EOFException e) {
            close();
            throw new IOException("TV disconnected.", e);
        } catch (IOException e) {
            close();
            throw e;
        }
    }

    private static final class Packet {
        final int type, first, second;
        final byte[] data;

        Packet(int type, int first, int second, byte[] data) {
            this.type = type;
            this.first = first;
            this.second = second;
            this.data = data;
        }
    }

    private static ByteBuffer buffer(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static byte[] terminated(String value) throws IOException {
        if (value.indexOf('\0') >= 0) throw new IOException("Unexpected NUL in ADB request.");
        return (value + '\0').getBytes(StandardCharsets.UTF_8);
    }

    private static int checksum(byte[] bytes, int count) {
        int sum = 0;
        for (int i = 0; i < count; i++) sum += bytes[i] & 0xff;
        return sum;
    }

    private static int tag(String name) {
        return ByteBuffer.wrap(name.getBytes(StandardCharsets.US_ASCII)).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }

    public boolean isClosed() {
        return socket.isClosed();
    }

    @Override public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Best effort when the connection has already been lost.
        }
    }
}
