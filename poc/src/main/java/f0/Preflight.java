package f0;

import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Pattern;

final class Preflight {
    enum Scope { REQUIRED_BOTH, CLIENT, SERVER, OPTIONAL, UNKNOWN }
    enum State { MISSING, DIFFERENT, MATCH, UNSUPPORTED, ERROR }
    record Result(State state, String version) {}

    private static final String PREFIX = "F0/1 create=";
    private static final Pattern VERSION = Pattern.compile("[0-9]+\\.[0-9]+\\.[0-9]+");

    // Only Create is mapped by the operator in this experiment. No inference from the catalog.
    static Optional<String> marker(String id, String version, Scope scope) {
        return scope == Scope.REQUIRED_BOTH && id.equals("create") && VERSION.matcher(version).matches()
                ? Optional.of(PREFIX + version) : Optional.empty();
    }

    static Result compare(String motd, Optional<String> local) {
        if (!motd.startsWith("F0/")) return new Result(State.UNSUPPORTED, "");
        if (!motd.startsWith(PREFIX)) return new Result(State.ERROR, "");
        String version = motd.substring(PREFIX.length());
        if (!VERSION.matcher(version).matches()) return new Result(State.ERROR, "");
        State state = local.isEmpty() ? State.MISSING : local.get().equals(version) ? State.MATCH : State.DIFFERENT;
        return new Result(state, version);
    }

    static Result query(Optional<String> local) {
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", 25585), 2000);
            socket.setSoTimeout(2000);
            // Status handshake: protocol 767 (1.21.1), host 127.0.0.1, port 25585, intent 1.
            socket.getOutputStream().write(new byte[] {
                    16, 0, (byte) 0xff, 5, 9, '1','2','7','.','0','.','0','.','1', 99, (byte) 241, 1,
                    1, 0 // status request
            });
            return readStatus(new DataInputStream(socket.getInputStream()), local);
        } catch (IOException | RuntimeException ex) {
            return new Result(State.ERROR, "");
        }
    }

    static Result readStatus(DataInputStream input, Optional<String> local) throws IOException {
        int length = readLength(input);
        byte[] bytes = input.readNBytes(length);
        if (bytes.length != length) throw new IOException("Truncated status");
        var packet = new DataInputStream(new ByteArrayInputStream(bytes));
        if (packet.readUnsignedByte() != 0) throw new IOException("Unexpected packet");
        int jsonLength = readLength(packet);
        if (jsonLength != packet.available()) throw new IOException("Invalid JSON length");
        String json = new String(packet.readNBytes(jsonLength), StandardCharsets.UTF_8);
        var description = JsonParser.parseString(json).getAsJsonObject().get("description");
        if (description.isJsonObject()) description = description.getAsJsonObject().get("text");
        return compare(description.getAsString(), local);
    }

    private static int readLength(DataInputStream input) throws IOException {
        int result = 0;
        for (int offset = 0; offset < 21; offset += 7) {
            int b = input.readUnsignedByte();
            result |= (b & 127) << offset;
            if (b < 128 && result <= 131072) return result;
        }
        throw new IOException("Invalid status length");
    }
}
