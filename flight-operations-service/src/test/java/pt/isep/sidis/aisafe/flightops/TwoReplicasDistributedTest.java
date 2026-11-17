package pt.isep.sidis.aisafe.flightops;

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

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Teste distribuído a sério: DUAS réplicas do Flight Ops (dois contextos Spring, portas e BDs diferentes) que se
 * conhecem como pares, e um servidor HTTP do JDK que faz de Aircraft, Routes e Airports. Verifica por HTTP real:
 * reencaminhamento do GET, sobreposição detetada num voo guardado no OUTRO shard, US213 e estatísticas agregadas e,
 * com uma réplica desligada, criação recusada (503) e estatísticas parciais.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TwoReplicasDistributedTest {

    private static ConfigurableApplicationContext r1;
    private static ConfigurableApplicationContext r2;
    private static int port1;
    private static int port2;
    private static HttpServer others;
    private static final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static final String ATCC = TestTokens.bearer("atcc", "ATCC");
    private static final String LIS_OPO = uuid("seed:LIS-OPO");
    private static final String SEED_TOA = uuid("seed-flight:r2-toa-1");

    private static String uuid(String key) {
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }

    @BeforeAll
    static void startTwoReplicas() throws IOException {
        others = fakeComponents();
        port1 = freePort();
        port2 = freePort();
        r1 = start("flightops-r1", port1, port2, "1");
        r2 = start("flightops-r2", port2, port1, "2");
    }

    @AfterAll
    static void stop() {
        if (r1 != null) r1.close();
        if (r2 != null && r2.isActive()) r2.close();
        if (others != null) others.stop(0);
    }

    private static ConfigurableApplicationContext start(String id, int port, int peerPort, String seedSet) {
        String fake = "http://localhost:" + others.getAddress().getPort();
        return new SpringApplicationBuilder(FlightOpsServiceApplication.class).run(
                "--server.port=" + port,
                "--spring.datasource.url=jdbc:h2:mem:" + id + ";DB_CLOSE_DELAY=-1",
                "--aisafe.replica.id=" + id,
                "--aisafe.replica.peers=http://localhost:" + peerPort,
                "--aisafe.remote.aircraft=" + fake,
                "--aisafe.remote.routes=" + fake,
                "--aisafe.remote.airports=" + fake,
                "--aisafe.bootstrap.seed-set=" + seedSet,
                "--spring.jmx.enabled=false");
    }

    /** Aircraft, Routes e Airports mínimos: só o que o US212 lê. */
    private static HttpServer fakeComponents() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        Map<String, String> aircraft = Map.of(
                "CS-TVA", "{\"registrationNumber\":\"CS-TVA\",\"modelName\":\"737-800\",\"seatingCapacity\":150,\"status\":\"AVAILABLE\"}",
                "CS-TVB", "{\"registrationNumber\":\"CS-TVB\",\"modelName\":\"737-800\",\"seatingCapacity\":150,\"status\":\"AVAILABLE\"}");
        server.createContext("/api/aircrafts/", ex -> reply(ex, aircraft.get(last(ex))));
        server.createContext("/api/aircraft-models/", ex -> reply(ex,
                "{\"modelName\":\"737-800\",\"manufacturer\":\"Boeing\",\"maximumRange\":5765}"));
        server.createContext("/api/routes/", ex -> reply(ex, last(ex).equals(LIS_OPO)
                ? "{\"id\":\"" + LIS_OPO + "\",\"originIata\":\"LIS\",\"destinationIata\":\"OPO\",\"estimatedFlightTimeMinutes\":55,"
                  + "\"minimumRangeKm\":500,\"minimumCapacity\":100,\"status\":\"ACTIVE\"}" : null));
        server.createContext("/api/airports/", ex -> reply(ex, "{\"iataCode\":\"" + last(ex) + "\",\"status\":\"OPERATIONAL\","
                + "\"certifiedModels\":[{\"manufacturer\":\"Boeing\",\"modelName\":\"737-800\"}]}"));
        server.start();
        return server;
    }

    private static String last(HttpExchange ex) {
        String p = ex.getRequestURI().getPath();
        return p.substring(p.lastIndexOf('/') + 1);
    }

    private static void reply(HttpExchange ex, String body) throws IOException {
        byte[] bytes = (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(body == null ? 404 : 200, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private static HttpResponse<String> send(String method, int port, String path, String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Authorization", ATCC)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private static String flight(String reg, String date, String time) {
        return """
                {"aircraftRegistration":"%s","routeId":"%s","date":"%s","time":"%s"}""".formatted(reg, LIS_OPO, date, time);
    }

    @Test
    @Order(1)
    void getIsForwardedToTheReplicaThatStoresTheFlight() throws Exception {
        HttpResponse<String> res = send("GET", port1, "/api/scheduled-flights/" + SEED_TOA, null);

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("X-Served-By")).hasValue("flightops-r2");
        assertThat(res.body()).contains("\"aircraftRegistration\":\"CS-TOA\"");
    }

    @Test
    @Order(2)
    void overlapIsDetectedInTheOtherShard() throws Exception {
        HttpResponse<String> created = send("POST", port1, "/api/scheduled-flights", flight("CS-TVB", "2026-12-01", "10:00"));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String id = JsonPath.read(created.body(), "$.id");

        HttpResponse<String> clash = send("POST", port2, "/api/scheduled-flights", flight("CS-TVB", "2026-12-01", "10:30"));
        assertThat(clash.statusCode()).isEqualTo(409);
        assertThat(clash.body()).contains(id, "flightops-r1");

        HttpResponse<String> after = send("POST", port2, "/api/scheduled-flights", flight("CS-TVB", "2026-12-01", "11:00"));
        assertThat(after.statusCode()).isEqualTo(201);
        assertThat(after.headers().firstValue("X-Served-By")).hasValue("flightops-r2");
    }

    @Test
    @Order(3)
    void flightsOfAnAircraftAndStatisticsJoinBothShards() throws Exception {
        HttpResponse<String> tvb = send("GET", port1, "/api/scheduled-flights?aircraft=CS-TVB", null);
        assertThat(tvb.statusCode()).isEqualTo(200);
        assertThat(tvb.body()).contains("flightops-r1", "flightops-r2"); // seeds + os dois criados acima

        HttpResponse<String> stats = send("GET", port2, "/api/scheduled-flights/stats/by-aircraft", null);
        assertThat(stats.headers().firstValue("X-Partial-Result")).hasValue("false");
        // CS-TVB: LIS→MAD (r1, 80) + LIS→FAO (r2, 45) + 2 × LIS→OPO (55) = 4 voos, 235 min
        assertThat(stats.body()).contains("{\"aircraftRegistration\":\"CS-TVB\",\"flights\":4,\"totalMinutes\":235}");

        HttpResponse<String> routes = send("GET", port1, "/api/scheduled-flights/stats/by-route", null);
        assertThat(routes.body()).contains("{\"routeId\":\"" + LIS_OPO + "\",\"flights\":4}");
    }

    @Test
    @Order(4)
    void withOneReplicaDownCreationIsRefusedAndStatisticsArePartial() throws Exception {
        r2.close();

        HttpResponse<String> refused = send("POST", port1, "/api/scheduled-flights", flight("CS-TVA", "2026-12-05", "08:00"));
        assertThat(refused.statusCode()).isEqualTo(503);
        assertThat(refused.body()).contains("Cannot confirm", String.valueOf(port2));

        HttpResponse<String> stats = send("GET", port1, "/api/scheduled-flights/stats/by-route", null);
        assertThat(stats.statusCode()).isEqualTo(200);
        assertThat(stats.headers().firstValue("X-Partial-Result")).hasValue("true");
    }
}
