package dev.mcmoddownloader.protocol;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.mcmoddownloader.core.Manifest;
import dev.mcmoddownloader.core.ModLoader;
import dev.mcmoddownloader.core.ServerInventory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/** A single cancellable status request. Address resolution belongs to the caller. */
public final class StatusQuery implements AutoCloseable {
    private static final int TIMEOUT_MILLIS = 5000;
    private static final int MAX_JSON_CHARS = 32767;
    private static final int MAX_JSON_BYTES = MAX_JSON_CHARS * 3;
    private static final int MAX_DEPTH = 32;
    private Socket active;
    private boolean closed;
    private boolean queried;
    private Map<String, String> hashes = Map.of();
    private Map<String, ServerInventory.Entry> inventory = Map.of();

    /** Untrusted lookup keys, available after the status request completes. */
    public Map<String, String> hashes() {
        return hashes;
    }

    /** Reference data from this response, with no authority to require or download a mod. */
    public Map<String, ServerInventory.Entry> inventory() { return inventory; }

    public StatusQuery() {}

    public Optional<Manifest> query(InetSocketAddress resolved, String host, int port, int protocol) throws IOException {
        if (resolved == null || resolved.isUnresolved() || host == null || host.isBlank() ||
                host.length() > 255 || host.indexOf('\0') >= 0 || port < 1 || port > 65535 || protocol < 0) {
            throw new IOException("Invalid status address or protocol");
        }
        var socket = new Socket();
        synchronized (this) {
            if (closed || queried) {
                socket.close();
                throw new IOException("Status query is closed or has already been used");
            }
            queried = true;
            active = socket;
        }
        long deadline = System.nanoTime() + TIMEOUT_MILLIS * 1_000_000L;
        try (socket) {
            socket.connect(resolved, remainingMillis(deadline));
            var output = new DataOutputStream(socket.getOutputStream());
            var handshake = new ByteArrayOutputStream();
            var fields = new DataOutputStream(handshake);
            writeVarInt(fields, 0);
            writeVarInt(fields, protocol);
            byte[] hostBytes = host.getBytes(StandardCharsets.UTF_8);
            writeVarInt(fields, hostBytes.length);
            fields.write(hostBytes);
            fields.writeShort(port);
            writeVarInt(fields, 1);
            writeVarInt(output, handshake.size());
            handshake.writeTo(output);
            output.write(new byte[] {1, 0});
            output.flush();

            var input = new TimedInput(socket, deadline);
            int packetLength = readVarInt(input);
            if (packetLength < 2 || packetLength > MAX_JSON_BYTES + 4) {
                throw new IOException("Status packet exceeds the size limit");
            }
            byte[] packetBytes = new byte[packetLength];
            new DataInputStream(input).readFully(packetBytes);
            var packet = new DataInputStream(new ByteArrayInputStream(packetBytes));
            if (readVarInt(packet) != 0) {
                throw new IOException("Unexpected status packet ID");
            }
            int jsonLength = readVarInt(packet);
            if (jsonLength < 1 || jsonLength > MAX_JSON_BYTES || jsonLength != packet.available()) {
                throw new IOException("Invalid status JSON length");
            }
            String json = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(packet.readNBytes(jsonLength))).toString();
            if (json.length() > MAX_JSON_CHARS) {
                throw new IOException("Status JSON exceeds the character limit");
            }
            Optional<Manifest> manifest = parseStatus(json);
            remainingMillis(deadline);
            synchronized (this) {
                if (closed) throw new IOException("Status query was cancelled");
            }
            return manifest;
        } finally {
            synchronized (this) {
                active = null;
            }
        }
    }

    private Optional<Manifest> parseStatus(String json) throws IOException {
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setLenient(false);
            JsonElement parsed = readJson(reader, 0);
            if (reader.peek() != JsonToken.END_DOCUMENT || !parsed.isJsonObject()) {
                throw new IOException("Invalid status object");
            }
            JsonObject status = parsed.getAsJsonObject();
            JsonElement description = status.get("description");
            if (description == null ? !validVersion(status.get("version")) : description.isJsonNull() ||
                    (description.isJsonPrimitive() && !description.getAsJsonPrimitive().isString())) {
                throw new IOException("Missing or invalid server description");
            }
            if (!status.has("mcmoddownloader")) {
                if (status.has("mcmoddownloader_v2")) throw new IOException("Missing legacy requirements extension");
                if (status.has("mcmoddownloader_inventory")) throw new IOException("Inventory without requirements extension");
                return Optional.empty();
            }
            JsonElement extension = status.get("mcmoddownloader");
            if (!extension.isJsonObject()) throw new IOException("Invalid requirements extension");
            if (extension.getAsJsonObject().has("error")) {
                throw new IOException("Server requirements are unavailable");
            }
            var manifest = Manifest.decode(extension.toString());
            if (status.has("mcmoddownloader_v2")) {
                var modern = status.get("mcmoddownloader_v2");
                if (!modern.isJsonObject() || !modern.getAsJsonObject().has("schema")
                        || !modern.getAsJsonObject().get("schema").toString().equals("2")) {
                    throw new IOException("Invalid modern requirements extension");
                }
                var versioned = Manifest.decode(modern.toString());
                if (!manifest.equals(versioned)) throw new IOException("Requirements extensions disagree");
                manifest = versioned;
            }
            if (status.has("mcmoddownloader_sha512")) {
                var supplied = status.getAsJsonObject("mcmoddownloader_sha512");
                var validated = new HashMap<String, String>();
                for (var requirement : manifest.requirements()) {
                    var hash = supplied.get(requirement.id());
                    if (hash == null) continue;
                    if (!hash.isJsonPrimitive() || !hash.getAsJsonPrimitive().isString()
                            || !hash.getAsString().matches("[0-9a-f]{128}")) {
                        throw new IOException("Invalid file hash");
                    }
                    validated.put(requirement.id(), hash.getAsString());
                }
                if (validated.size() != supplied.size()) throw new IOException("Hash outside requirements");
                hashes = Map.copyOf(validated);
            }
            if (status.has("mcmoddownloader_inventory")) {
                var reference = ServerInventory.decode(status.get("mcmoddownloader_inventory"));
                if (manifest.platform().loader() == ModLoader.NEOFORGE
                        && reference.keySet().stream().anyMatch(id -> id.contains("-"))) {
                    throw new IOException("Invalid NeoForge inventory ID");
                }
                for (var required : manifest.requirements()) {
                    var entry = reference.get(required.id());
                    if (entry != null && (!entry.version().equals(required.version())
                            || hashes.containsKey(required.id()) && !entry.sha512().equals(hashes.get(required.id())))) {
                        throw new IOException("Inventory and requirements disagree");
                    }
                }
                inventory = reference;
            }
            return Optional.of(manifest);
        } catch (IllegalArgumentException | IllegalStateException | ClassCastException ex) {
            throw new IOException("Invalid requirements status", ex);
        }
    }

    private static boolean validVersion(JsonElement value) {
        if (value == null || !value.isJsonObject()) return false;
        JsonObject version = value.getAsJsonObject();
        JsonElement name = version.get("name");
        JsonElement protocol = version.get("protocol");
        return name != null && name.isJsonPrimitive() && name.getAsJsonPrimitive().isString() &&
                protocol != null && protocol.isJsonPrimitive() && protocol.getAsJsonPrimitive().isNumber() &&
                protocol.getAsString().matches("[0-9]{1,10}") && Long.parseLong(protocol.getAsString()) <= Integer.MAX_VALUE;
    }

    private static JsonElement readJson(JsonReader reader, int depth) throws IOException {
        if (depth > MAX_DEPTH) throw new IOException("Status JSON nesting exceeds the limit");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                reader.beginObject();
                var object = new JsonObject();
                var names = new HashSet<String>();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (!names.add(name)) throw new IOException("Duplicate status JSON field");
                    object.add(name, readJson(reader, depth + 1));
                }
                reader.endObject();
                yield object;
            }
            case BEGIN_ARRAY -> {
                reader.beginArray();
                var array = new JsonArray();
                while (reader.hasNext()) array.add(readJson(reader, depth + 1));
                reader.endArray();
                yield array;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(reader.nextString()));
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NULL -> {
                reader.nextNull();
                yield JsonNull.INSTANCE;
            }
            default -> throw new IOException("Invalid status JSON token");
        };
    }

    private static int remainingMillis(long deadline) throws SocketTimeoutException {
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0) throw new SocketTimeoutException("Status query timed out");
        return (int) Math.max(1, (nanos + 999_999L) / 1_000_000L);
    }

    private static int readVarInt(InputStream input) throws IOException {
        int value = 0;
        for (int bytes = 0; bytes < 5; bytes++) {
            int next = input.read();
            if (next < 0) throw new EOFException("Truncated status packet");
            if (bytes == 4 && (next & 0xf0) != 0) throw new IOException("Invalid status VarInt");
            value |= (next & 127) << (bytes * 7);
            if ((next & 128) == 0) {
                if (value < 0 || (bytes > 0 && next == 0)) throw new IOException("Invalid status VarInt");
                return value;
            }
        }
        throw new IOException("Status VarInt is too long");
    }

    private static void writeVarInt(DataOutputStream output, int value) throws IOException {
        while ((value & ~127) != 0) {
            output.writeByte((value & 127) | 128);
            value >>>= 7;
        }
        output.writeByte(value);
    }

    @Override
    public void close() {
        Socket socket;
        synchronized (this) {
            closed = true;
            socket = active;
        }
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // Cancellation is best effort. Every blocking read also has a deadline.
            }
        }
    }

    private static final class TimedInput extends InputStream {
        private final Socket socket;
        private final InputStream input;
        private final long deadline;

        private TimedInput(Socket socket, long deadline) throws IOException {
            this.socket = socket;
            this.input = socket.getInputStream();
            this.deadline = deadline;
        }

        @Override
        public int read() throws IOException {
            socket.setSoTimeout(remainingMillis(deadline));
            return input.read();
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            socket.setSoTimeout(remainingMillis(deadline));
            return input.read(bytes, offset, length);
        }
    }
}
