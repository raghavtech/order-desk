package com.orderdesk;

import com.orderdesk.order.OrderService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** Menu, orders and the kitchen end to end over HTTP, with each role doing its part. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class OrderFlowTest {
    static final JsonMapper JSON = JsonMapper.builder().build();

    static final Path data;

    static {
        try {
            data = java.nio.file.Files.createTempDirectory("orderdesk-flow");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("orderdesk.data-dir", () -> data.toString());
    }

    @LocalServerPort
    int port;

    @Autowired
    OrderService orderService;

    record Res(int status, JsonNode json) {}

    class Browser {
        final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

        Res send(String method, String path, String body) throws Exception {
            var b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Content-Type", "application/json")
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            var res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            return new Res(res.statusCode(), res.body().isEmpty() ? null : JSON.readTree(res.body()));
        }

        Res get(String path) throws Exception {
            return send("GET", path, null);
        }

        Res post(String path, String body) throws Exception {
            return send("POST", path, body);
        }
    }

    Browser owner;
    Browser front;
    Browser kitchen;
    JsonNode menu;

    String item(String name) {
        for (JsonNode i : menu.path("items")) {
            if (i.path("name").asString().equals(name)) {
                return i.path("id").asString();
            }
        }
        throw new AssertionError("No item " + name);
    }

    String modifier(String name) {
        for (JsonNode g : menu.path("groups")) {
            for (JsonNode m : g.path("modifiers")) {
                if (m.path("name").asString().equals(name)) {
                    return m.path("id").asString();
                }
            }
        }
        throw new AssertionError("No modifier " + name);
    }

    String tikkaOrder(String name, String extra) {
        return "{\"customerName\":\"" + name + "\",\"phone\":\"(555) 201-3344\",\"allergyNote\":\"dairy allergy\",\"channel\":\"STAFF_PHONE\","
                + "\"lines\":[{\"itemId\":\"" + item("Chicken tikka") + "\",\"qty\":2,\"modifierIds\":[\"" + modifier("Hot") + "\"]},"
                + "{\"itemId\":\"" + item("Garlic naan") + "\",\"qty\":1,\"modifierIds\":[]}]" + extra + "}";
    }

    @BeforeAll
    void setUp() throws Exception {
        owner = new Browser();
        assertThat(owner.post("/api/setup", "{\"shopName\":\"Spice Route\",\"ownerName\":\"Asha\",\"username\":\"asha\",\"password\":\"curry-leaf-42\"}").status()).isEqualTo(200);
        owner.post("/api/staff", "{\"username\":\"ravi\",\"name\":\"Ravi\",\"role\":\"RECEPTIONIST\",\"password\":\"front-desk-1\"}");
        owner.post("/api/staff", "{\"username\":\"kitchen\",\"name\":\"Kitchen\",\"role\":\"KITCHEN\",\"password\":\"tandoor-oven\"}");
        front = new Browser();
        assertThat(front.post("/api/auth/login", "{\"username\":\"ravi\",\"password\":\"front-desk-1\"}").status()).isEqualTo(200);
        kitchen = new Browser();
        assertThat(kitchen.post("/api/auth/login", "{\"username\":\"kitchen\",\"password\":\"tandoor-oven\"}").status()).isEqualTo(200);
    }

    @Test
    @Order(1)
    void theSampleMenuLoadsOnceAndOnlyForTheOwner() throws Exception {
        assertThat(front.post("/api/menu/sample", null).status()).isEqualTo(403);
        Res r = owner.post("/api/menu/sample", null);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.json().path("items").asInt()).isGreaterThan(25);
        assertThat(owner.post("/api/menu/sample", null).status()).isEqualTo(400);
        menu = kitchen.get("/api/menu").json();
        assertThat(menu.path("stations")).hasSize(4);
    }

    @Test
    @Order(2)
    void aCartMissingARequiredChoiceIsRefusedWithTheReason() throws Exception {
        String body = "{\"customerName\":\"Sam\",\"lines\":[{\"itemId\":\"" + item("Chicken tikka") + "\",\"qty\":1,\"modifierIds\":[]}]}";
        Res r = front.post("/api/orders", body);
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.json().path("problems").get(0).path("code").asString()).isEqualTo("MISSING_CHOICE");
        assertThat(r.json().path("error").asString()).isEqualTo("Choose a spice level for Chicken tikka.");
    }

    @Test
    @Order(3)
    void checkPricesAndQuotesWithoutPlacing() throws Exception {
        Res r = front.post("/api/orders/check", tikkaOrder("Sam", ""));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.json().path("priced").path("subtotalCents").asLong()).isEqualTo(2 * 1399 + 449);
        assertThat(r.json().path("priced").path("warnings").get(0).path("allergen").asString()).isEqualTo("milk");
        assertThat(r.json().path("quote").path("leadMinutes").asInt()).isEqualTo(18);
    }

    String placed;

    @Test
    @Order(4)
    void placingNumbersTheOrderAndRecordsTheCustomer() throws Exception {
        Res r = front.post("/api/orders", tikkaOrder("Sam", ""));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.json().path("number").asInt()).isEqualTo(101);
        assertThat(r.json().path("state").asString()).isEqualTo("PLACED");
        assertThat(r.json().path("phone").asString()).isEqualTo("+15552013344");
        assertThat(r.json().path("lines").get(0).path("modifiers").get(0).path("name").asString()).isEqualTo("Hot");
        placed = r.json().path("id").asString();
        assertThat(front.post("/api/orders", tikkaOrder("Lee", "")).json().path("number").asInt()).isEqualTo(102);
        Res c = front.get("/api/customers/lookup?phone=5552013344");
        assertThat(c.json().path("name").asString()).isEqualTo("Lee");
        assertThat(c.json().path("orderCount").asInt()).isEqualTo(2);
        assertThat(kitchen.post("/api/orders", tikkaOrder("Kim", "")).status()).isEqualTo(403);
    }

    @Test
    @Order(5)
    void theKitchenMovesTicketsButCantHandThemOver() throws Exception {
        String act = "/api/orders/" + placed + "/actions";
        assertThat(kitchen.post(act, "{\"action\":\"START\"}").json().path("state").asString()).isEqualTo("IN_PROGRESS");
        // An edit after the kitchen started flags the ticket as changed.
        Res e = front.send("PUT", "/api/orders/" + placed, tikkaOrder("Sam", ",\"notes\":\"no onions\""));
        assertThat(e.status()).isEqualTo(200);
        assertThat(e.json().path("changedAt").isNull()).isFalse();
        assertThat(e.json().path("state").asString()).isEqualTo("IN_PROGRESS");
        assertThat(kitchen.post(act, "{\"action\":\"READY\"}").json().path("state").asString()).isEqualTo("READY");
        assertThat(kitchen.post(act, "{\"action\":\"READY\"}").status()).isEqualTo(409);
        assertThat(kitchen.post(act, "{\"action\":\"PICKED_UP\"}").status()).isEqualTo(403);
        assertThat(front.post(act, "{\"action\":\"PAID\"}").json().path("paymentState").asString()).isEqualTo("PAID_AT_COUNTER");
        assertThat(front.post(act, "{\"action\":\"PICKED_UP\"}").json().path("state").asString()).isEqualTo("PICKED_UP");
        JsonNode history = front.get("/api/orders/" + placed + "/history").json();
        assertThat(history.findValuesAsString("type")).containsExactly("placed", "started", "edited", "ready", "paid", "picked up");
        assertThat(history.get(1).path("actorName").asString()).isEqualTo("Kitchen");
    }

    @Test
    @Order(6)
    void cancellingAStartedOrderNeedsAReason() throws Exception {
        String id = front.post("/api/orders", tikkaOrder("Mia", "")).json().path("id").asString();
        kitchen.post("/api/orders/" + id + "/actions", "{\"action\":\"START\"}");
        assertThat(front.post("/api/orders/" + id + "/actions", "{\"action\":\"CANCEL\"}").status()).isEqualTo(400);
        Res r = front.post("/api/orders/" + id + "/actions", "{\"action\":\"CANCEL\",\"reason\":\"Customer changed their mind\"}");
        assertThat(r.json().path("state").asString()).isEqualTo("CANCELLED");
        assertThat(r.json().path("cancelReason").asString()).isEqualTo("Customer changed their mind");
    }

    @Test
    @Order(7)
    void an86dItemCantBeOrderedAndComesBack() throws Exception {
        String naan = item("Garlic naan");
        assertThat(kitchen.post("/api/menu/items/" + naan + "/available", "{\"available\":false}").status()).isEqualTo(403);
        assertThat(front.post("/api/menu/items/" + naan + "/available", "{\"available\":false}").status()).isEqualTo(200);
        Res r = front.post("/api/orders", tikkaOrder("Raj", ""));
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.json().path("problems").get(0).path("code").asString()).isEqualTo("ITEM_UNAVAILABLE");
        front.post("/api/menu/items/" + naan + "/available", "{\"available\":true}");
        assertThat(front.post("/api/orders", tikkaOrder("Raj", "")).status()).isEqualTo(200);
    }

    @Test
    @Order(8)
    void aLaterPickupWaitsAndFiresOnTime() throws Exception {
        long later = System.currentTimeMillis() + 3 * 60 * 60_000L;
        Res r = front.post("/api/orders", tikkaOrder("Ana", ",\"requestedAt\":" + later));
        assertThat(r.json().path("state").asString()).isEqualTo("SCHEDULED");
        String id = r.json().path("id").asString();
        long fireAt = r.json().path("fireAt").asLong();
        assertThat(fireAt).isLessThan(r.json().path("promisedAt").asLong());
        var fire = OrderService.class.getDeclaredMethod("fireDue", long.class);
        fire.setAccessible(true);
        fire.invoke(orderService, fireAt + 1);
        assertThat(kitchen.get("/api/orders/" + id).json().path("state").asString()).isEqualTo("PLACED");
        assertThat(kitchen.get("/api/orders/kitchen").json().findValuesAsString("id")).contains(id);
    }

    @Test
    @Order(9)
    void searchFindsByNumberAndPhone() throws Exception {
        assertThat(front.get("/api/orders/search?q=%23101").json().get(0).path("customerName").asString()).isEqualTo("Sam");
        assertThat(front.get("/api/orders/search?q=555-201-3344").json().size()).isGreaterThanOrEqualTo(5);
    }
}
