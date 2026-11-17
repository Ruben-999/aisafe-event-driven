package pt.isep.sidis.aisafe.routes;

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
import java.io.OutputStream;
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
 * Duas réplicas reais do Routes (dois contextos Spring, portas e BDs diferentes) a falar por HTTP, e um
 * <b>Airports simulado</b> (servidor HTTP do JDK) com os aeroportos do bootstrap do Airports:
 * GET reencaminhado, pesquisa e rede agregadas (incluindo um itinerário com pernas em shards diferentes),
 * unicidade entre shards, alterações na réplica dona e respostas parciais depois de desligar uma réplica.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TwoReplicasDistributedTest {

    private static final Map<String, String> AIRPORTS = Map.of(
            "OPO", "{\"iataCode\":\"OPO\",\"latitude\":41.2481,\"longitude\":-8.6814,\"status\":\"OPERATIONAL\"}",
            "LIS", "{\"iataCode\":\"LIS\",\"latitude\":38.7742,\"longitude\":-9.1342,\"status\":\"OPERATIONAL\"}",
            "MAD", "{\"iataCode\":\"MAD\",\"latitude\":40.4936,\"longitude\":-3.5668,\"status\":\"OPERATIONAL\"}",
            "JFK", "{\"iataCode\":\"JFK\",\"latitude\":40.6413,\"longitude\":-73.7781,\"status\":\"OPERATIONAL\"}");

    private static HttpServer airportsStub;
    private static ConfigurableApplicationContext r1;
    private static ConfigurableApplicationContext r2;
    private static int port1;
    private static int port2;
    private static final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static final String ATCC = TestTokens.bearer("atcc", "ATCC");
    private static final String MAD_LHR = seedId("MAD-LHR"); // guardada na r2

    @BeforeAll
    static void start() throws IOException {
        airportsStub = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        airportsStub.createContext("/api/airports/", exchange -> {
            String iata = exchange.getRequestURI().getPath().substring("/api/airports/".length()).toUpperCase();
            String body = AIRPORTS.get(iata);
            byte[] bytes = (body == null ? "{\"status\":404}" : body).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(body == null ? 404 : 200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        airportsStub.start();
        port1 = freePort();
        port2 = freePort();
        r1 = startReplica("routes-r1", port1, port2, "1");
        r2 = startReplica("routes-r2", port2, port1, "2");
    }

    @AfterAll
    static void stop() {
        if (r1 != null) r1.close();
        if (r2 != null && r2.isActive()) r2.close();
        if (airportsStub != null) airportsStub.stop(0);
    }

    private static ConfigurableApplicationContext startReplica(String id, int port, int peerPort, String seedSet) {
        return new SpringApplicationBuilder(RoutesServiceApplication.class).run(
                "--server.port=" + port,
                "--spring.datasource.url=jdbc:h2:mem:" + id + ";DB_CLOSE_DELAY=-1",
                "--aisafe.replica.id=" + id,
                "--aisafe.replica.peers=http://localhost:" + peerPort,
                "--aisafe.remote.airports=http://localhost:" + airportsStub.getAddress().getPort(),
                "--aisafe.bootstrap.seed-set=" + seedSet,
                "--spring.jmx.enabled=false");
    }

    private static String seedId(String pair) {
        return UUID.nameUUIDFromBytes(("seed:" + pair).getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private static HttpResponse<String> send(String method, int port, String path, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json").header("Authorization", ATCC)
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @Order(1)
    void getIsForwardedToTheReplicaThatStoresTheRoute() throws Exception {
        HttpResponse<String> res = send("GET", port1, "/api/routes/" + MAD_LHR, null);

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("X-Served-By")).hasValue("routes-r2");
        assertThat(res.body()).contains("\"storedOn\":\"routes-r2\"", "\"originIata\":\"MAD\"");
    }

    @Test
    @Order(2)
    void searchAndNetworkAggregateBothShards() throws Exception {
        HttpResponse<String> all = send("GET", port2, "/api/routes/search", null);
        assertThat(all.body()).contains("routes-r1", "routes-r2", "\"destinationIata\":\"FAO\"", "\"destinationIata\":\"JFK\"");

        HttpResponse<String> distance = send("GET", port1, "/api/routes/network/total-distance", null);
        assertThat(distance.body()).contains("\"activeRoutes\":7");

        // LIS→MAD está na r1 e MAD→JFK na r2: o itinerário só existe juntando os dois shards
        HttpResponse<String> alternatives = send("GET", port1, "/api/routes/alternatives?origin=LIS&destination=JFK", null);
        assertThat(alternatives.statusCode()).isEqualTo(200);
        assertThat(alternatives.body()).contains("\"numberOfStops\":1", "\"homeReplica\":\"routes-r1\"", "\"homeReplica\":\"routes-r2\"");
    }

    @Test
    @Order(3)
    void createUsesAirportsAndUniquenessIsCheckedOnTheOtherShard() throws Exception {
        HttpResponse<String> created = send("POST", port1, "/api/routes", """
                {"originIata":"OPO","destinationIata":"MAD","estimatedFlightTimeMinutes":75,"minimumRangeKm":1000,"minimumCapacity":120}""");
        assertThat(created.statusCode()).isEqualTo(201);
        assertThat(created.body()).contains("\"distanceKm\":438.1", "\"storedOn\":\"routes-r1\"");

        HttpResponse<String> duplicate = send("POST", port1, "/api/routes", """
                {"originIata":"MAD","destinationIata":"JFK","estimatedFlightTimeMinutes":500,"minimumRangeKm":6000,"minimumCapacity":200}""");
        assertThat(duplicate.statusCode()).isEqualTo(409);
        assertThat(duplicate.body()).contains("routes-r2");
    }

    @Test
    @Order(4)
    void updatesRunOnTheOwnerReplica() throws Exception {
        HttpResponse<String> deactivated = send("PATCH", port1, "/api/routes/" + MAD_LHR, "{\"status\":\"INACTIVE\"}");
        assertThat(deactivated.statusCode()).isEqualTo(200);
        assertThat(deactivated.headers().firstValue("X-Served-By")).hasValue("routes-r2");
        assertThat(send("GET", port2, "/api/routes/" + MAD_LHR, null).body()).contains("\"status\":\"INACTIVE\"");

        // a dona recusa (já está inativa) e a recusa chega ao cliente
        assertThat(send("PATCH", port1, "/api/routes/" + MAD_LHR, "{\"status\":\"INACTIVE\"}").statusCode()).isEqualTo(409);

        HttpResponse<String> history = send("GET", port1, "/api/routes/" + MAD_LHR + "/history", null);
        assertThat(history.body()).contains("Route created.", "Route deactivated.");
    }

    @Test
    @Order(5)
    void routeCountsPerAirportAggregateAllShards() throws Exception {
        // contrato para o Airports: só BACKOFFICE ou serviços (aqui, a chave de serviço dos testes)
        assertThat(send("GET", port2, "/api/routes/stats/by-airport", null).statusCode()).isEqualTo(403); // ATCC
        HttpResponse<String> counts = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port2
                + "/api/routes/stats/by-airport")).header("X-Service-Key", "test-service-key").build(),
                HttpResponse.BodyHandlers.ofString());
        // MAD: LIS→MAD (r1), OPO→MAD (criada na r1), MAD→LHR, MAD→JFK (r2)
        assertThat(counts.body()).contains("{\"iataCode\":\"MAD\",\"routeCount\":4}");
    }

    @Test
    @Order(6)
    void whenAPeerIsDownResultsArePartial() throws Exception {
        r2.close();

        HttpResponse<String> search = send("GET", port1, "/api/routes/search", null);
        assertThat(search.statusCode()).isEqualTo(200);
        assertThat(search.headers().firstValue("X-Partial-Result")).hasValue("true");
        assertThat(search.body()).contains("routes-r1").doesNotContain("routes-r2");

        HttpResponse<String> missing = send("GET", port1, "/api/routes/" + MAD_LHR, null);
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(missing.body()).contains("\"partial\":true");
    }
}
