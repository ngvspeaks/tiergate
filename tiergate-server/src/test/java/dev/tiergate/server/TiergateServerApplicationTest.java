package dev.tiergate.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class TiergateServerApplicationTest {

    @Autowired
    private Environment env;

    @LocalServerPort
    private int port;

    @Test
    void listensOnLoopbackOnlyByDefault() throws Exception {
        InetAddress address = InetAddress.getByName(env.getProperty("server.address"));
        assertTrue(address.isLoopbackAddress(), "server.address must default to loopback: " + address);
    }

    @Test
    void errorResponsesCarryNoExceptionDetail() throws Exception {
        HttpResponse<String> res = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/no-such-path")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(404, res.statusCode());
        assertFalse(res.body().contains("trace"), res.body());
        assertFalse(res.body().contains("exception"), res.body());
    }
}
