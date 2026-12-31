package f0;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static f0.Preflight.*;

public final class ProbeTest {
    private static int checks;

    private static void check(boolean ok, String scenario) {
        if (!ok) throw new AssertionError(scenario);
        System.out.println("PASS " + scenario);
        checks++;
    }

    private static DataInputStream input(byte[] data) {
        return new DataInputStream(new ByteArrayInputStream(data));
    }

    public static void main(String[] args) throws IOException {
        String motd = marker("create", "6.0.10", Scope.REQUIRED_BOTH).orElseThrow();
        for (Scope scope : Scope.values()) {
            if (scope != Scope.REQUIRED_BOTH) check(marker("create", "6.0.10", scope).isEmpty(), "exclude " + scope);
        }
        check(marker("other", "6.0.10", Scope.REQUIRED_BOTH).isEmpty(), "outside experiment");
        check(compare(motd, Optional.empty()).equals(new Result(State.MISSING, "6.0.10")), "missing");
        check(compare(motd, Optional.of("6.0.9")).state() == State.DIFFERENT, "different");
        check(compare(motd, Optional.of("6.0.10")).state() == State.MATCH, "match");
        check(compare("A Minecraft Server", Optional.empty()).state() == State.UNSUPPORTED, "no marker");
        check(compare(motd + "/file", Optional.empty()).state() == State.ERROR, "malformed marker");
        byte[] json = ("{\"description\":{\"text\":\"" + motd + "\"}}").getBytes(StandardCharsets.UTF_8);
        byte[] frame = new byte[json.length + 3];
        frame[0] = (byte) (json.length + 2);
        frame[2] = (byte) json.length;
        System.arraycopy(json, 0, frame, 3, json.length);
        check(readStatus(input(frame), Optional.empty()).state() == State.MISSING, "status packet");
        for (byte[] bad : new byte[][] {{8, 0}, {-1, -1, 127}, {2, 0, 4}, {2, 1, 0}}) {
            try {
                readStatus(input(bad), Optional.empty());
                throw new AssertionError("Bad packet accepted");
            } catch (IOException expected) {
                check(true, expected.getMessage());
            }
        }
        System.out.println("F0 checks=" + checks);
    }
}
