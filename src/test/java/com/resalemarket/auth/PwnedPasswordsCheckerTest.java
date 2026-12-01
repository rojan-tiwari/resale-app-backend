package com.resalemarket.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The look-up against the range service, with a small local server standing in for it. */
class PwnedPasswordsCheckerTest {

    private HttpServer server;
    private final AtomicReference<String> requestedPath = new AtomicReference<>();
    private final AtomicReference<String> paddingHeader = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String body = "";
    private volatile long delayMillis;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/range/", exchange -> {
            requestedPath.set(exchange.getRequestURI().getPath());
            paddingHeader.set(exchange.getRequestHeaders().getFirst("Add-Padding"));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private PwnedPasswordsChecker checker(boolean enabled, Duration timeout) {
        return new PwnedPasswordsChecker(new PasswordProperties(enabled, "http://127.0.0.1:" + server.getAddress().getPort() + "/range/", timeout));
    }

    private static String sha1(String value) throws Exception {
        return HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("SHA-1").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void aPasswordWhoseSuffixIsInTheAnswerIsBreached() throws Exception {
        String hash = sha1("a leaked password");
        body = "0000000000000000000000000000000000A:0\r\n" + hash.substring(5) + ":42\r\n" + "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF:3";

        assertThat(checker(true, Duration.ofSeconds(2)).isBreached("a leaked password")).isTrue();
    }

    @Test
    void onlyTheFirstFiveCharactersOfTheHashAreSentAndPaddingIsAsked() throws Exception {
        body = "";
        status = 200;
        checker(true, Duration.ofSeconds(2)).isBreached("a leaked password");

        assertThat(requestedPath.get()).isEqualTo("/range/" + sha1("a leaked password").substring(0, 5));
        assertThat(requestedPath.get()).doesNotContain("leaked");
        assertThat(paddingHeader.get()).isEqualTo("true");
    }

    @Test
    void aPaddingEntryWithCountZeroDoesNotCount() throws Exception {
        body = sha1("a fine password").substring(5) + ":0\r\n";

        assertThat(checker(true, Duration.ofSeconds(2)).isBreached("a fine password")).isFalse();
    }

    @Test
    void aSuffixThatIsNotListedIsNotBreached() {
        body = "0000000000000000000000000000000000A:12\r\n";

        assertThat(checker(true, Duration.ofSeconds(2)).isBreached("my tea garden is far away")).isFalse();
    }

    @Test
    void whenTheServiceFailsThePasswordIsAccepted() {
        status = 503;
        body = "unavailable";

        assertThat(checker(true, Duration.ofSeconds(2)).isBreached("my tea garden is far away")).isFalse();
    }

    @Test
    void whenTheServiceIsTooSlowThePasswordIsAccepted() {
        delayMillis = 1_500;

        long started = System.nanoTime();
        assertThat(checker(true, Duration.ofMillis(300)).isBreached("my tea garden is far away")).isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(1));
    }

    @Test
    void whenTheServiceCannotBeReachedThePasswordIsAccepted() {
        server.stop(0);

        assertThat(checker(true, Duration.ofSeconds(1)).isBreached("my tea garden is far away")).isFalse();
    }

    @Test
    void whileSwitchedOffNothingIsCalled() {
        requestedPath.set(null);

        assertThat(checker(false, Duration.ofSeconds(2)).isBreached("a leaked password")).isFalse();
        assertThat(requestedPath.get()).isNull();
    }

    @Test
    void theSettingsRefuseAPlainHttpAddressAndANonPositiveTimeout() {
        assertThatThrownBy(() -> new PasswordProperties(true, "http://api.example/range/", Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("https");
        assertThatThrownBy(() -> new PasswordProperties(false, "https://api.example/range/", Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
