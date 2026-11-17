package pt.isep.sidis.aisafe.maintenance;

import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceTemplate;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Teste distribuído a sério: DUAS réplicas do Maintenance (dois contextos Spring, portas e BDs diferentes) que se
 * conhecem como pares, e um <b>Aircraft simulado</b> (servidor HTTP do JDK) que guarda o estado das aeronaves e
 * regista cada PATCH de estado. Verifica por HTTP real: reencaminhamento do GET, agregação dos shards, a Saga a mudar
 * o estado no Aircraft, a conclusão executada na réplica dona, a verificação de manutenções em curso noutros shards,
 * a replicação dos templates e, com uma réplica desligada, respostas parciais e a decisão prudente da Saga.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TwoReplicasDistributedTest {

    private static ConfigurableApplicationContext r1;
    private static ConfigurableApplicationContext r2;
    private static int port1;
    private static int port2;
    private static FakeAircraft aircraft;
    private static final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static final String TECH = TestTokens.bearer("technician", "MAINTENANCE_TECHNICIAN");
    private static final String SUPERVISOR = TestTokens.bearer("supervisor", "MAINTENANCE_SUPERVISOR");
    private static final String BO = TestTokens.bearer("backoffice", "BACKOFFICE_OPERATOR");
    private static final String A_CHECK = MaintenanceTemplate.idFor("A-Check");
    private static final String SEED_TOA = UUID.nameUUIDFromBytes("seed:r2-toa-c".getBytes(StandardCharsets.UTF_8)).toString();

    @BeforeAll
    static void startTwoReplicas() throws IOException {
        aircraft = new FakeAircraft();
        aircraft.put("CS-TVA", "737-800", "AVAILABLE");
        aircraft.put("CS-TOA", "A330-900", "AVAILABLE");
        aircraft.put("CS-TNB", "A320", "AVAILABLE");
        port1 = freePort();
        port2 = freePort();
        r1 = start("maintenance-r1", port1, port2, "1");
        r2 = start("maintenance-r2", port2, port1, "2");
    }

    @AfterAll
    static void stop() {
        if (r1 != null) r1.close();
        if (r2 != null && r2.isActive()) r2.close();
        if (aircraft != null) aircraft.server.stop(0);
    }

    private static ConfigurableApplicationContext start(String id, int port, int peerPort, String seedSet) {
        return new SpringApplicationBuilder(MaintenanceServiceApplication.class).run(
                "--server.port=" + port,
                "--spring.datasource.url=jdbc:h2:mem:" + id + ";DB_CLOSE_DELAY=-1",
                "--aisafe.replica.id=" + id,
                "--aisafe.replica.peers=http://localhost:" + peerPort,
                "--aisafe.remote.aircraft=http://localhost:" + aircraft.port(),
                "--aisafe.bootstrap.seed-set=" + seedSet,
                "--spring.jmx.enabled=false");
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private static HttpResponse<String> send(String method, int port, String path, String token, String body,
                                             String... headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", token);
        if (headers.length > 0) b.headers(headers);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> internal(int port, String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("X-Service-Key", "test-service-key").GET().build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private static String newRecord(String reg, String templateId) {
        return """
                {"aircraftRegistration":"%s","templateId":"%s","description":"Distributed test",
                 "startDate":"2026-10-14","expectedDurationMinutes":240,"componentCategory":"AIRFRAME"}"""
                .formatted(reg, templateId);
    }

    private static String complete(int port, String id, long version) throws Exception {
        HttpResponse<String> res = send("PATCH", port, "/api/maintenance-records/" + id + "/complete", TECH,
                "{\"notes\":\"Done\",\"cost\":1000}", "If-Match", "\"" + version + "\"");
        assertThat(res.statusCode()).as(res.body()).isEqualTo(200);
        return res.headers().firstValue("X-Aircraft-Status-Action").orElseThrow();
    }

    @Test
    @Order(1)
    void getIsForwardedToTheReplicaThatStoresTheRecord() throws Exception {
        assertThat(internal(port1, "/internal/maintenance-records/" + SEED_TOA).statusCode()).isEqualTo(404);

        HttpResponse<String> res = send("GET", port1, "/api/maintenance-records/" + SEED_TOA, TECH, null);

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("X-Served-By")).hasValue("maintenance-r2");
        assertThat(res.body()).contains("\"aircraftRegistration\":\"CS-TOA\"", "\"homeReplica\":\"maintenance-r2\"");
    }

    @Test
    @Order(2)
    void searchAggregatesBothShards() throws Exception {
        HttpResponse<String> res = send("GET", port2, "/api/maintenance-records/search?status=COMPLETED", TECH, null);

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("X-Partial-Result")).hasValue("false");
        assertThat(res.body()).contains("CS-TVA", "CS-TVB", "CS-TOA", "CS-TNB");
    }

    @Test
    @Order(3)
    void sagaOpensOnOneReplicaAndCompletesOnTheOwnerThroughTheOther() throws Exception {
        HttpResponse<String> created = send("POST", port1, "/api/maintenance-records", TECH, newRecord("CS-TOA", A_CHECK));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        assertThat(created.headers().firstValue("X-Aircraft-Status-Action")).hasValue("SET_UNDER_MAINTENANCE");
        assertThat(aircraft.status("CS-TOA")).isEqualTo("UNDER_MAINTENANCE");
        String id = JsonPath.read(created.body(), "$.id");

        // Pedido chega à r2; a conclusão (e o passo remoto da Saga) corre na r1, dona do registo.
        HttpResponse<String> done = send("PATCH", port2, "/api/maintenance-records/" + id + "/complete", TECH,
                "{\"notes\":\"Done\",\"cost\":1000}", "If-Match", "\"0\"");
        assertThat(done.statusCode()).as(done.body()).isEqualTo(200);
        assertThat(done.headers().firstValue("X-Served-By")).hasValue("maintenance-r1");
        assertThat(done.headers().firstValue("X-Aircraft-Status-Action")).hasValue("SET_AVAILABLE");
        assertThat(aircraft.status("CS-TOA")).isEqualTo("AVAILABLE");
        assertThat(aircraft.patches).containsSubsequence("CS-TOA→UNDER_MAINTENANCE", "CS-TOA→AVAILABLE");
    }

    @Test
    @Order(4)
    void aircraftStaysUnderMaintenanceWhileAnotherShardHasOngoingWork() throws Exception {
        HttpResponse<String> onR1 = send("POST", port1, "/api/maintenance-records", TECH, newRecord("CS-TNB", A_CHECK));
        HttpResponse<String> onR2 = send("POST", port2, "/api/maintenance-records", SUPERVISOR, newRecord("CS-TNB", A_CHECK));
        assertThat(onR1.statusCode()).isEqualTo(201);
        assertThat(onR2.headers().firstValue("X-Aircraft-Status-Action")).hasValue("KEPT_UNDER_MAINTENANCE");

        assertThat(complete(port2, JsonPath.read(onR2.body(), "$.id"), 0)).isEqualTo("KEPT_UNDER_MAINTENANCE");
        assertThat(aircraft.status("CS-TNB")).isEqualTo("UNDER_MAINTENANCE");
        assertThat(complete(port1, JsonPath.read(onR1.body(), "$.id"), 0)).isEqualTo("SET_AVAILABLE");
        assertThat(aircraft.status("CS-TNB")).isEqualTo("AVAILABLE");
    }

    @Test
    @Order(5)
    void newTemplateIsReplicatedToThePeer() throws Exception {
        HttpResponse<String> created = send("POST", port1, "/api/maintenance-templates", BO, """
                {"templateName":"Weekly Check","templateType":"INSPECTION","calendarDays":7,
                 "checklist":["Walk-around"],"applicableModels":["A320"]}""");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);

        String path = "/internal/maintenance-templates";
        boolean replicated = false;
        for (int i = 0; i < 50 && !replicated; i++) { // propagação assíncrona: esperar até 5 s
            Thread.sleep(100);
            replicated = internal(port2, path).body().contains("Weekly Check");
        }
        assertThat(replicated).isTrue();
    }

    @Test
    @Order(6)
    void withOneReplicaDownAnswersArePartialAndTheSagaDoesNotRiskReleasing() throws Exception {
        HttpResponse<String> opened = send("POST", port1, "/api/maintenance-records", TECH, newRecord("CS-TVA", A_CHECK));
        assertThat(opened.statusCode()).isEqualTo(201);
        r2.close();

        HttpResponse<String> search = send("GET", port1, "/api/maintenance-records/search?aircraft=CS-TVA", TECH, null);
        assertThat(search.statusCode()).isEqualTo(200);
        assertThat(search.headers().firstValue("X-Partial-Result")).hasValue("true");
        assertThat(search.headers().firstValue("X-Unavailable-Replicas").orElse("")).contains(String.valueOf(port2));

        // A r2 pode ter outra manutenção em curso da CS-TVA: não se liberta a aeronave sem confirmar.
        assertThat(complete(port1, JsonPath.read(opened.body(), "$.id"), 0)).isEqualTo("UNCHANGED_PEERS_UNAVAILABLE");
        assertThat(aircraft.status("CS-TVA")).isEqualTo("UNDER_MAINTENANCE");
    }

    /** Aircraft mínimo: GET aeronave / frota / modelo e PATCH de estado com controlo de versão (409 se desatualizada). */
    static final class FakeAircraft {

        private static final Pattern STATUS = Pattern.compile("\"status\"\\s*:\\s*\"([A-Z_]+)\"");
        private static final Pattern VERSION = Pattern.compile("\"version\"\\s*:\\s*(\\d+)");

        final HttpServer server;
        final List<String> patches = new CopyOnWriteArrayList<>();
        private final Map<String, String[]> fleet = new ConcurrentHashMap<>(); // reg → {model, status, version}

        FakeAircraft() throws IOException {
            server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/api/aircrafts", this::aircrafts);
            server.createContext("/api/aircraft-models/", ex -> reply(ex, 200,
                    "{\"modelName\":\"" + last(ex) + "\",\"manufacturer\":\"Test\"}"));
            server.start();
        }

        int port() { return server.getAddress().getPort(); }

        void put(String reg, String model, String status) { fleet.put(reg, new String[]{model, status, "0"}); }

        String status(String reg) { return fleet.get(reg)[1]; }

        private synchronized void aircrafts(HttpExchange ex) throws IOException {
            String path = ex.getRequestURI().getPath();
            if (path.equals("/api/aircrafts")) {
                StringBuilder items = new StringBuilder();
                fleet.forEach((reg, a) -> items.append(items.isEmpty() ? "" : ",").append(json(reg, a)));
                reply(ex, 200, "{\"_embedded\":{\"aircrafts\":[" + items + "]},\"page\":{\"totalPages\":1}}");
                return;
            }
            String reg = path.split("/")[3];
            String[] a = fleet.get(reg);
            if (a == null) {
                reply(ex, 404, "{}");
            } else if ("PATCH".equals(ex.getRequestMethod())) {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                Matcher s = STATUS.matcher(body);
                Matcher v = VERSION.matcher(body);
                if (!s.find() || !v.find() || !v.group(1).equals(a[2])) {
                    reply(ex, 409, "{\"detail\":\"stale version\"}");
                    return;
                }
                a[1] = s.group(1);
                a[2] = String.valueOf(Long.parseLong(a[2]) + 1);
                patches.add(reg + "→" + a[1]);
                reply(ex, 200, json(reg, a));
            } else {
                reply(ex, 200, json(reg, a));
            }
        }

        private static String json(String reg, String[] a) {
            return "{\"registrationNumber\":\"%s\",\"modelName\":\"%s\",\"status\":\"%s\",\"version\":%s}"
                    .formatted(reg, a[0], a[1], a[2]);
        }

        private static String last(HttpExchange ex) {
            String p = ex.getRequestURI().getPath();
            return p.substring(p.lastIndexOf('/') + 1);
        }

        private static void reply(HttpExchange ex, int status, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        }
    }
}
