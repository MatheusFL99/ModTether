package dev.mcmoddownloader.protocol;

import static org.junit.jupiter.api.Assertions.*;

import dev.mcmoddownloader.core.Manifest;
import dev.mcmoddownloader.core.ServerInventory;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class StatusQueryTest {
    @Test void receivesReferenceVersionsWithoutPromotingThemToRequirements() throws Exception {
        var manifest = new Manifest("1.21.1", "21.1.269", List.of());
        var tracks = new ServerInventory.Entry("tracks", "Create Tracks+", "1.0.6b7", "a".repeat(128));
        String status = "{\"description\":\"reference\",\"mcmoddownloader\":" + manifest.encode()
                + ",\"mcmoddownloader_inventory\":" + ServerInventory.encode(List.of(tracks)) + "}";
        try (var server = responder(response(status)); var query = new StatusQuery()) {
            assertTrue(query.query(server.address(), "localhost", 25565, 767).orElseThrow().requirements().isEmpty());
            assertEquals(java.util.Map.of("tracks", tracks), query.inventory());
            assertTrue(query.hashes().isEmpty());
        }
        String orphan = status.replace("\"mcmoddownloader\":" + manifest.encode() + ",", "");
        try (var server = responder(response(orphan)); var query = new StatusQuery()) {
            assertThrows(IOException.class, () -> query.query(server.address(), "localhost", 25565, 767));
        }
    }

    @Test void rejectsInventoryThatDisagreesWithDeclaredVersionsOrHashesOrLoaderIds() throws Exception {
        var manifest = new Manifest("1.21.1", "21.1.269", List.of(new Manifest.Requirement("tracks", "Create Tracks+", "1.0.6b7")));
        for (var entry : List.of(new ServerInventory.Entry("tracks", "Create Tracks+", "1.0.6b6", "a".repeat(128)),
                new ServerInventory.Entry("tracks", "Create Tracks+", "1.0.6b7", "b".repeat(128)),
                new ServerInventory.Entry("invalid-id", "Invalid", "1", ""))) {
            String status = "{\"description\":\"reference\",\"mcmoddownloader\":" + manifest.encode()
                    + ",\"mcmoddownloader_sha512\":{\"tracks\":\"" + "a".repeat(128) + "\"}"
                    + ",\"mcmoddownloader_inventory\":" + ServerInventory.encode(List.of(entry)) + "}";
            try (var server = responder(response(status)); var query = new StatusQuery()) {
                assertThrows(IOException.class, () -> query.query(server.address(), "localhost", 25565, 767));
            }
        }
    }
    private static final String VANILLA = "{\"description\":{\"text\":\"Original MOTD\"},\"version\":{\"name\":\"1.21.1\",\"protocol\":767}}";

    @Test void negotiatesModernExtensionAndReadsLegacyServers() throws Exception {
        var manifest = new Manifest("1.21.1", "21.1.269",
                List.of(new Manifest.Requirement("create", "Create", "6.0.10")));
        String prefix = "{\"description\":\"schema migration\",\"mcmoddownloader\":" + manifest.encodeLegacy();
        String hashes = ",\"mcmoddownloader_sha512\":{\"create\":\"" + "a".repeat(128) + "\"}";
        for (var suffix : List.of("", ",\"mcmoddownloader_v2\":" + manifest.encode())) {
            try (var server = responder(response(prefix + hashes + suffix + "}")); var query = new StatusQuery()) {
                assertEquals(manifest, query.query(server.address(), "localhost", 25565, 767).orElseThrow());
                assertEquals(java.util.Map.of("create", "a".repeat(128)), query.hashes());
            }
        }
    }

    @Test void neverDowngradesToLegacyAfterAnInvalidOrConflictingModernAdvertisement() throws Exception {
        var manifest = new Manifest("1.21.1", "21.1.269", List.of());
        String prefix = "{\"description\":\"schema migration\",\"mcmoddownloader\":" + manifest.encodeLegacy()
                + ",\"mcmoddownloader_v2\":";
        for (var modern : List.of("null", "[]", "{\"error\":\"unavailable\"}", manifest.encodeLegacy(),
                manifest.encode().replace("\"schema\":2", "\"schema\":999"),
                manifest.encode().replace("21.1.269", "21.1.268"),
                manifest.encode().replace("neoforge", "fabric"))) {
            try (var server = responder(response(prefix + modern + "}")); var query = new StatusQuery()) {
                assertThrows(IOException.class, () -> query.query(server.address(), "localhost", 25565, 767), modern);
            }
        }
        String orphan = "{\"description\":\"schema migration\",\"mcmoddownloader_v2\":" + manifest.encode() + "}";
        try (var server = responder(response(orphan)); var query = new StatusQuery()) {
            assertThrows(IOException.class, () -> query.query(server.address(), "localhost", 25565, 767));
        }
    }

    @Test
    void vanillaStatusHasNoRequirementsAndUsesOnlyStatusHandshake() throws Exception {
        try (var server = new Fixture(socket -> {
            var input = new DataInputStream(socket.getInputStream());
            int handshakeLength = readVarInt(input);
            assertTrue(handshakeLength < 300);
            assertEquals(0, readVarInt(input));
            assertEquals(767, readVarInt(input));
            int hostLength = readVarInt(input);
            assertEquals("example.test", new String(input.readNBytes(hostLength), StandardCharsets.UTF_8));
            assertEquals(25565, input.readUnsignedShort());
            assertEquals(1, readVarInt(input));
            assertEquals(1, readVarInt(input));
            assertEquals(0, readVarInt(input));
            socket.getOutputStream().write(response(VANILLA));
            assertEquals(-1, input.read());
        }); var query = new StatusQuery()) {
            assertTrue(query.query(server.address(), "example.test", 25565, 767).isEmpty());
            server.await();
        }
    }

    @Test
    void readsManifestWithoutDependingOnMotdTextOrUnknownStatusFields() throws Exception {
        var manifest = new Manifest("1.21.1", "21.1.269",
                List.of(new Manifest.Requirement("create", "Create", "6.0.10")));
        String status = VANILLA.substring(0, VANILLA.length() - 1) +
                ",\"proxy\":{\"name\":\"test\"},\"mcmoddownloader\":" + manifest.encode() + "}";
        try (var server = responder(response(status)); var query = new StatusQuery()) {
            assertEquals(manifest, query.query(server.address(), "localhost", 25565, 767).orElseThrow());
        }
    }

    @Test
    void onlyAcceptsSha512HintsForDeclaredRequirements() throws Exception {
        var manifest = new Manifest("1.21.1", "21.1.269",
                List.of(new Manifest.Requirement("create", "Create", "6.0.10")));
        String prefix = "{\"description\":\"F3\",\"mcmoddownloader\":" + manifest.encode()
                + ",\"mcmoddownloader_sha512\":";
        String hash = "a".repeat(128);
        String hints = "{\"create\":\"" + hash + "\"}";
        try (var server = responder(response(prefix + hints + "}")); var query = new StatusQuery()) {
            assertEquals(manifest, query.query(server.address(), "localhost", 25565, 767).orElseThrow());
            assertEquals(java.util.Map.of("create", hash), query.hashes());
        }
        for (String invalid : List.of("null", "[]", hints.replace("create", "optional"),
                hints.replace(hash, "../evil.jar"), hints.replace(hash, "https://example.org/evil.jar"))) {
            try (var server = responder(response(prefix + invalid + "}")); var query = new StatusQuery()) {
                assertThrows(IOException.class, () -> query.query(server.address(), "localhost", 25565, 767));
            }
        }
    }

    @Test
    void acceptsStatusWhoseEmptyDescriptionWasOmittedByTheGameCodec() throws Exception {
        try (var server = responder(response("{\"version\":{\"name\":\"1.21.1\",\"protocol\":767}}"));
                var query = new StatusQuery()) {
            assertTrue(query.query(server.address(), "localhost", 25565, 767).isEmpty());
        }
    }

    @Test
    void malformedOrUnavailableStatusCannotBeReportedAsUnsupported() throws Exception {
        for (String json : List.of("{}", "[]", "{\"description\":null}", "{\"version\":{\"name\":\"x\",\"protocol\":\"767\"}}",
                "{\"description\":\"ok\",\"mcmoddownloader\":null}",
                "{\"description\":\"ok\",\"mcmoddownloader\":{\"error\":\"unavailable\"}}",
                "{\"description\":\"ok\",\"mcmoddownloader\":{\"schema\":999}}",
                "{\"description\":\"ok\",\"mcmoddownloader\":{}}", "{description:'ok'}",
                "{\"description\":\"ok\"} {}")) {
            try (var server = responder(response(json)); var query = new StatusQuery()) {
                assertThrows(IOException.class, () -> query.query(server.address(), "localhost", 25565, 767), json);
            }
        }
    }

    @Test
    void rejectsDuplicateFieldsAndDeeplyNestedStatus() throws Exception {
        for (String json : List.of("{\"description\":\"ok\",\"description\":\"changed\"}",
                "{\"description\":{\"text\":\"one\",\"text\":\"two\"}}",
                "{\"description\":\"ok\",\"x\":" + "[".repeat(40) + "0" + "]".repeat(40) + "}")) {
            try (var server = responder(response(json)); var query = new StatusQuery()) {
                assertThrows(IOException.class, () -> query.query(server.address(), "localhost", 25565, 767), json);
            }
        }
    }

    @Test
    void rejectsTruncationWrongPacketMalformedVarintsAndInvalidUtf8() throws Exception {
        for (byte[] bytes : List.of(new byte[] {10, 0, 5, '{'}, new byte[] {2, 1, 0},
                new byte[] {(byte) 128, 0}, new byte[] {(byte) 255, (byte) 255, (byte) 255, 127},
                new byte[] {3, 0, 1, (byte) 0xff}, new byte[] {4, 0, 1, '{', 0})) {
            try (var server = responder(bytes); var query = new StatusQuery()) {
                assertThrows(IOException.class, () -> query.query(server.address(), "localhost", 25565, 767));
            }
        }
    }

    @Test
    void rejectsOversizedStatusBeforeParsing() throws Exception {
        String json = "{\"description\":\"" + "x".repeat(32767) + "\"}";
        try (var server = responder(response(json)); var query = new StatusQuery()) {
            assertThrows(IOException.class, () -> query.query(server.address(), "localhost", 25565, 767));
        }
    }

    @Test
    void closeBeforeResolutionFinishesPreventsConnectingAndReuse() throws Exception {
        try (var server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")); var query = new StatusQuery()) {
            query.close();
            assertThrows(IOException.class, () -> query.query(
                    new InetSocketAddress("127.0.0.1", server.getLocalPort()), "localhost", 25565, 767));
            server.setSoTimeout(100);
            assertThrows(SocketTimeoutException.class, server::accept);
        }
        try (var server = responder(response(VANILLA)); var query = new StatusQuery()) {
            assertTrue(query.query(server.address(), "localhost", 25565, 767).isEmpty());
            assertThrows(IOException.class, () -> query.query(server.address(), "localhost", 25565, 767));
        }
    }

    @Test
    void closeInterruptsAnActiveRead() throws Exception {
        var waiting = new CountDownLatch(1);
        try (var server = new Fixture(socket -> {
            readRequest(socket);
            waiting.countDown();
            assertEquals(-1, socket.getInputStream().read());
        }); var query = new StatusQuery()) {
            var result = new CompletableFuture<Throwable>();
            Thread worker = Thread.ofPlatform().daemon().start(() -> {
                try {
                    query.query(server.address(), "localhost", 25565, 767);
                    result.complete(new AssertionError("Query unexpectedly succeeded"));
                } catch (Throwable ex) {
                    result.complete(ex);
                }
            });
            assertTrue(waiting.await(2, TimeUnit.SECONDS));
            query.close();
            assertInstanceOf(IOException.class, result.get(2, TimeUnit.SECONDS));
            worker.join(1000);
            assertFalse(worker.isAlive());
            server.await();
        }
    }

    @Test
    void timeoutCoversTheWholeResponseWhenBytesKeepArriving() throws Exception {
        try (var server = new Fixture(socket -> {
            readRequest(socket);
            var output = socket.getOutputStream();
            output.write(100);
            output.flush();
            for (int index = 0; index < 30; index++) {
                try {
                    output.write(0);
                    output.flush();
                    Thread.sleep(250);
                } catch (IOException ex) {
                    return;
                }
            }
        }); var query = new StatusQuery()) {
            assertTimeoutPreemptively(Duration.ofSeconds(7), () ->
                    assertThrows(SocketTimeoutException.class, () -> query.query(server.address(), "localhost", 25565, 767)));
        }
    }

    private static Fixture responder(byte[] response) throws IOException {
        return new Fixture(socket -> {
            readRequest(socket);
            socket.getOutputStream().write(response);
        });
    }

    private static void readRequest(Socket socket) throws IOException {
        var input = new DataInputStream(socket.getInputStream());
        assertTrue(input.readNBytes(readVarInt(input)).length > 0);
        assertEquals(1, readVarInt(input));
        assertEquals(0, readVarInt(input));
    }

    private static byte[] response(String json) throws IOException {
        byte[] text = json.getBytes(StandardCharsets.UTF_8);
        var packet = new ByteArrayOutputStream();
        var fields = new DataOutputStream(packet);
        fields.writeByte(0);
        writeVarInt(fields, text.length);
        fields.write(text);
        var result = new ByteArrayOutputStream();
        writeVarInt(new DataOutputStream(result), packet.size());
        packet.writeTo(result);
        return result.toByteArray();
    }

    private static int readVarInt(DataInputStream input) throws IOException {
        int value = 0;
        for (int offset = 0; offset < 35; offset += 7) {
            int next = input.readUnsignedByte();
            value |= (next & 127) << offset;
            if ((next & 128) == 0) return value;
        }
        throw new IOException("Invalid fixture VarInt");
    }

    private static void writeVarInt(DataOutputStream output, int value) throws IOException {
        while ((value & ~127) != 0) {
            output.writeByte((value & 127) | 128);
            value >>>= 7;
        }
        output.writeByte(value);
    }

    @FunctionalInterface
    private interface Exchange {
        void run(Socket socket) throws Exception;
    }

    private static final class Fixture implements AutoCloseable {
        private final ServerSocket listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        private final CompletableFuture<Void> result = new CompletableFuture<>();
        private final Thread worker;
        private volatile Socket connection;

        private Fixture(Exchange exchange) throws IOException {
            listener.setSoTimeout(3000);
            worker = Thread.ofPlatform().daemon().start(() -> {
                try (var socket = listener.accept()) {
                    connection = socket;
                    socket.setSoTimeout(8000);
                    exchange.run(socket);
                    result.complete(null);
                } catch (Throwable ex) {
                    result.completeExceptionally(ex);
                }
            });
        }

        private InetSocketAddress address() {
            return new InetSocketAddress("127.0.0.1", listener.getLocalPort());
        }

        private void await() throws Exception {
            result.get(3, TimeUnit.SECONDS);
        }

        @Override
        public void close() throws Exception {
            listener.close();
            if (connection != null) connection.close();
            worker.join(1000);
            assertFalse(worker.isAlive(), "Fixture server did not stop");
            if (result.isCompletedExceptionally()) result.get();
        }
    }
}
