package pt.isep.sidis.aisafe.airports;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Duas réplicas reais do Airports (dois contextos Spring, portas e BDs diferentes) a falar por HTTP:
 * GET reencaminhado, pesquisa agregada, unicidade entre shards, comandos executados na réplica dona (incluindo
 * recusas da dona devolvidas ao cliente) e respostas parciais depois de desligar uma réplica.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TwoReplicasDistributedTest {

    private static ConfigurableApplicationContext r1;
    private static ConfigurableApplicationContext r2;
    private static int port1;
    private static int port2;
    private static final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static final String ATCC = TestTokens.bearer("atcc", "ATCC");
    private static final String BO = TestTokens.bearer("backoffice", "BACKOFFICE_OPERATOR");

    @BeforeAll
    static void startTwoReplicas() throws IOException {
        port1 = freePort();
        port2 = freePort();
        r1 = start("airports-r1", port1, port2, "1");
        r2 = start("airports-r2", port2, port1, "2");
    }

    @AfterAll
    static void stop() {
        if (r1 != null) r1.close();
        if (r2 != null && r2.isActive()) r2.close();
    }

    private static ConfigurableApplicationContext start(String id, int port, int peerPort, String seedSet) {
        return new SpringApplicationBuilder(AirportsServiceApplication.class).run(
                "--server.port=" + port,
                "--spring.datasource.url=jdbc:h2:mem:" + id + ";DB_CLOSE_DELAY=-1",
                "--aisafe.replica.id=" + id,
                "--aisafe.replica.peers=http://localhost:" + peerPort,
                "--aisafe.bootstrap.seed-set=" + seedSet,
                "--spring.jmx.enabled=false");
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private static HttpResponse<String> send(String method, int port, String path, String token, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", token);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @Order(1)
    void getIsForwardedToTheReplicaThatStoresTheAirport() throws Exception {
        HttpResponse<String> res = send("GET", port1, "/api/airports/MAD", ATCC, null);

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("X-Served-By")).hasValue("airports-r2");
        assertThat(res.body()).contains("\"storedOn\":\"airports-r2\"", "Madrid");
    }

    @Test
    @Order(2)
    void searchAndGroupingAggregateBothShards() throws Exception {
        HttpResponse<String> all = send("GET", port2, "/api/airports", ATCC, null);
        assertThat(all.body()).contains("OPO", "LIS", "FAO", "MAD", "LHR", "JFK");

        HttpResponse<String> grouped = send("GET", port1, "/api/airports/grouped?by=country", ATCC, null);
        assertThat(grouped.body()).contains("\"groupKey\":\"Portugal\",\"count\":3", "\"groupKey\":\"Spain\"");
    }

    @Test
    @Order(3)
    void duplicateIataIsDetectedOnAnotherShard() throws Exception {
        HttpResponse<String> res = send("POST", port1, "/api/airports", BO, """
                {"iataCode":"JFK","name":"Fake","city":"X","country":"Y","timezone":"UTC","latitude":0,"longitude":0,
                 "runways":[{"name":"01/19","length":1000,"orientation":"01"}]}""");
        assertThat(res.statusCode()).isEqualTo(409);
        assertThat(res.body()).contains("airports-r2");
    }

    @Test
    @Order(4)
    void commandsRunOnTheOwnerReplica() throws Exception {
        HttpResponse<String> closed = send("PATCH", port1, "/api/airports/LHR/status", BO, "{\"state\":\"CLOSED\"}");
        assertThat(closed.statusCode()).isEqualTo(200);
        assertThat(closed.headers().firstValue("X-Served-By")).hasValue("airports-r2");
        assertThat(send("GET", port2, "/api/airports/LHR", ATCC, null).body()).contains("\"status\":\"CLOSED\"");

        // a dona recusa (transição para o mesmo estado) e a recusa chega ao cliente
        HttpResponse<String> again = send("PATCH", port1, "/api/airports/LHR/status", BO, "{\"state\":\"CLOSED\"}");
        assertThat(again.statusCode()).isEqualTo(409);

        HttpResponse<String> gate = send("POST", port1, "/api/airports/JFK/facilities", BO, "{\"type\":\"GATE\",\"identifier\":\"B22\"}");
        assertThat(gate.statusCode()).isEqualTo(200);
        assertThat(gate.body()).contains("B22");
    }

    @Test
    @Order(5)
    void wrongRoleIs403AndNoTokenIs401OverRealHttp() throws Exception {
        assertThat(send("POST", port1, "/api/airports", ATCC, "{}").statusCode()).isEqualTo(403);
        assertThat(send("GET", port1, "/internal/airports", BO, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", port1, "/api/airports/OPO", null, null).statusCode()).isEqualTo(401);
    }

    @Test
    @Order(6)
    void whenAPeerIsDownResultsArePartial() throws Exception {
        r2.close();

        HttpResponse<String> search = send("GET", port1, "/api/airports", ATCC, null);
        assertThat(search.statusCode()).isEqualTo(200);
        assertThat(search.headers().firstValue("X-Partial-Result")).hasValue("true");
        assertThat(search.body()).contains("OPO").doesNotContain("MAD");

        HttpResponse<String> mad = send("GET", port1, "/api/airports/MAD", ATCC, null);
        assertThat(mad.statusCode()).isEqualTo(404);
        assertThat(mad.body()).contains("\"partial\":true");
    }
}
