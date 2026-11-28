package com.orderdesk;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** The skeleton end to end over HTTP: setup, sign-in, roles, staff rules and settings. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SkeletonTest {
    @TempDir
    static Path data;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("orderdesk.data-dir", () -> data.toString());
    }

    @LocalServerPort
    int port;

    record Res(int status, String body) {}

    class Browser {
        final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

        Res send(String method, String path, String json) throws Exception {
            var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .header("Content-Type", "application/json")
                    .method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
            var res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            return new Res(res.statusCode(), res.body());
        }
    }

    Browser owner;

    @BeforeEach
    void setUp() throws Exception {
        owner = new Browser();
        Res status = owner.send("GET", "/api/status", null);
        if (status.body().contains("\"setupRequired\":true")) {
            Res r = owner.send("POST", "/api/setup",
                    "{\"shopName\":\"Spice Route\",\"ownerName\":\"Asha Rao\",\"username\":\"asha\",\"password\":\"curry-leaf-42\"}");
            assertThat(r.status()).isEqualTo(200);
        } else {
            assertThat(owner.send("POST", "/api/auth/login", "{\"username\":\"asha\",\"password\":\"curry-leaf-42\"}").status()).isEqualTo(200);
        }
    }

    @Test
    void setupRunsOnlyOnce() throws Exception {
        Res again = new Browser().send("POST", "/api/setup",
                "{\"shopName\":\"Other\",\"ownerName\":\"Mallory\",\"username\":\"mallory\",\"password\":\"12345678\"}");
        assertThat(again.status()).isEqualTo(409);
    }

    @Test
    void signedOutCallsAreRefused() throws Exception {
        assertThat(new Browser().send("GET", "/api/settings", null).status()).isEqualTo(401);
    }

    @Test
    void kitchenCannotOpenOwnerPages() throws Exception {
        owner.send("POST", "/api/staff", "{\"username\":\"kitchen-a\",\"name\":\"Kitchen A\",\"role\":\"KITCHEN\",\"password\":\"tandoor-oven\"}");
        Browser kitchen = new Browser();
        Res login = kitchen.send("POST", "/api/auth/login", "{\"username\":\"kitchen-a\",\"password\":\"tandoor-oven\"}");
        assertThat(login.status()).isEqualTo(200);
        assertThat(login.body()).contains("\"owner\":false", "\"canPlayRecordings\":false");
        assertThat(kitchen.send("GET", "/api/auth/me", null).status()).isEqualTo(200);
        assertThat(kitchen.send("GET", "/api/settings", null).status()).isEqualTo(403);
        assertThat(kitchen.send("GET", "/api/staff", null).status()).isEqualTo(403);
    }

    @Test
    void deactivatingSomeoneEndsTheirSession() throws Exception {
        Res created = owner.send("POST", "/api/staff", "{\"username\":\"ravi\",\"name\":\"Ravi\",\"role\":\"RECEPTIONIST\",\"password\":\"front-desk-1\"}");
        String id = created.body().replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");
        Browser ravi = new Browser();
        assertThat(ravi.send("POST", "/api/auth/login", "{\"username\":\"ravi\",\"password\":\"front-desk-1\"}").status()).isEqualTo(200);
        assertThat(owner.send("PUT", "/api/staff/" + id, "{\"name\":\"Ravi\",\"role\":\"RECEPTIONIST\",\"active\":false}").status()).isEqualTo(200);
        assertThat(ravi.send("GET", "/api/auth/me", null).status()).isEqualTo(401);
        assertThat(new Browser().send("POST", "/api/auth/login", "{\"username\":\"ravi\",\"password\":\"front-desk-1\"}").status()).isEqualTo(401);
    }

    @Test
    void theLastOwnerCannotBeRemoved() throws Exception {
        String me = owner.send("GET", "/api/auth/me", null).body().replaceAll(".*\"staff\":\\{\"id\":\"([^\"]+)\".*", "$1");
        Res r = owner.send("PUT", "/api/staff/" + me, "{\"name\":\"Asha Rao\",\"role\":\"RECEPTIONIST\",\"active\":true}");
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.body()).contains("at least one active owner");
    }

    @Test
    void settingsKeepTheRecordingDefaultsAndRejectBadChanges() throws Exception {
        Res s = owner.send("GET", "/api/settings", null);
        assertThat(s.body()).contains("\"audioRetentionDays\":7", "\"playbackRoles\":[\"OWNER\"]", "\"retentionDays\":30");
        Res bad = owner.send("PUT", "/api/settings", "{\"business\":{\"name\":\"Spice Route\"},\"recording\":{\"audioRetentionDays\":0}}");
        assertThat(bad.status()).isEqualTo(400);
        Res ok = owner.send("PUT", "/api/settings", "{\"business\":{\"name\":\"Spice Route Express\"},\"recording\":{\"audioRetentionDays\":14}}");
        assertThat(ok.status()).isEqualTo(200);
        assertThat(owner.send("GET", "/api/auth/me", null).body()).contains("\"shop\":\"Spice Route Express\"");
        owner.send("PUT", "/api/settings", "{\"business\":{\"name\":\"Spice Route\"}}");
    }

    @Test
    void crossOriginPostsAreRefused() throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth/logout"))
                .header("Origin", "http://evil.example").POST(HttpRequest.BodyPublishers.noBody()).build();
        assertThat(owner.http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
    }
}
