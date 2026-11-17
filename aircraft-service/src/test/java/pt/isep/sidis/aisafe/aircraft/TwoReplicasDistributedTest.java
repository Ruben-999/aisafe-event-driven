package pt.isep.sidis.aisafe.aircraft;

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
 * Teste distribuído a sério: arranca DUAS réplicas do Aircraft (dois processos Spring, portas e BDs
 * diferentes) que se conhecem como pares, e verifica por HTTP real:
 * reencaminhamento P2P do GET, agregação da pesquisa, propagação dos modelos, escrita reencaminhada para a
 * réplica dona e, depois de desligar uma réplica, respostas parciais em vez de falhas.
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
        r1 = start("aircraft-r1", port1, port2, "1");
        r2 = start("aircraft-r2", port2, port1, "2");
    }

    @AfterAll
    static void stop() {
        if (r1 != null) r1.close();
        if (r2 != null && r2.isActive()) r2.close();
    }

    private static ConfigurableApplicationContext start(String id, int port, int peerPort, String seedSet) {
        return new SpringApplicationBuilder(AircraftServiceApplication.class).run(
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

    private static HttpResponse<String> send(String method, int port, String path, String token, String body)
            throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", token);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> internal(int port, String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("X-Service-Key", "test-service-key").GET().build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @Order(1)
    void getIsForwardedToThePeerThatStoresTheAircraft() throws Exception {
        // CS-TOA faz parte do shard da r2; o pedido chega à r1.
        assertThat(internal(port1, "/internal/aircrafts/CS-TOA").statusCode()).isEqualTo(404);

        HttpResponse<String> res = send("GET", port1, "/api/aircrafts/CS-TOA", ATCC, null);

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("X-Served-By")).hasValue("aircraft-r2");
        assertThat(res.body()).contains("\"storedOn\":\"aircraft-r2\"");
    }

    @Test
    @Order(2)
    void searchAggregatesBothShards() throws Exception {
        HttpResponse<String> res = send("GET", port1, "/api/aircrafts?size=50", ATCC, null);

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("X-Partial-Result")).hasValue("false");
        assertThat(res.body()).contains("CS-TVA", "CS-TNA", "CS-TOA", "PR-AXA").contains("\"totalElements\":6");
    }

    @Test
    @Order(3)
    void newModelIsReplicatedToThePeer() throws Exception {
        HttpResponse<String> created = send("POST", port1, "/api/aircraft-models", BO, """
                {"manufacturer":"Airbus","modelName":"A321neo","standardCapacity":220,
                 "fuelCapacity":32940,"maximumRange":7400,"cruisingSpeed":833}""");
        assertThat(created.statusCode()).isEqualTo(201);

        int status = 0;
        for (int i = 0; i < 50 && status != 200; i++) { // propagação assíncrona: esperar até 5 s
            Thread.sleep(100);
            status = internal(port2, "/internal/aircraft-models/A321neo").statusCode();
        }
        assertThat(status).isEqualTo(200);

        // e já pode ser usado para registar aeronaves na r2
        HttpResponse<String> aircraft = send("POST", port2, "/api/aircrafts", BO, """
                {"registrationNumber":"CS-TJA","modelName":"A321neo","manufacturingDate":"2024-01-10","seatingCapacity":220}""");
        assertThat(aircraft.statusCode()).isEqualTo(201);
    }

    @Test
    @Order(4)
    void duplicateRegistrationIsDetectedAcrossShards() throws Exception {
        HttpResponse<String> res = send("POST", port1, "/api/aircrafts", BO, """
                {"registrationNumber":"CS-TOA","modelName":"A320","manufacturingDate":"2020-01-10","seatingCapacity":150}""");

        assertThat(res.statusCode()).isEqualTo(409);
        assertThat(res.body()).contains("aircraft-r2");
    }

    @Test
    @Order(5)
    void statusChangeIsForwardedToTheOwner() throws Exception {
        HttpResponse<String> res = send("PATCH", port1, "/api/aircrafts/CS-TOA/status", ATCC,
                "{\"status\":\"UNDER_MAINTENANCE\",\"version\":0}");

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue("X-Served-By")).hasValue("aircraft-r2");
        assertThat(internal(port2, "/internal/aircrafts/CS-TOA").body()).contains("UNDER_MAINTENANCE");

        HttpResponse<String> stale = send("PATCH", port1, "/api/aircrafts/CS-TOA/status", ATCC,
                "{\"status\":\"AVAILABLE\",\"version\":0}");
        assertThat(stale.statusCode()).isEqualTo(409);
    }

    @Test
    @Order(6)
    void wrongRoleIs403AndNoTokenIs401OverRealHttp() throws Exception {
        String tech = TestTokens.bearer("technician", "MAINTENANCE_TECHNICIAN");
        assertThat(send("POST", port1, "/api/aircraft-models", tech, "{}").statusCode()).isEqualTo(403);
        assertThat(send("GET", port1, "/internal/aircrafts", BO, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", port1, "/api/aircrafts/CS-TVA", null, null).statusCode()).isEqualTo(401);
    }

    @Test
    @Order(7)
    void whenAPeerIsDownResultsArePartialInsteadOfFailing() throws Exception {
        r2.close();

        HttpResponse<String> search = send("GET", port1, "/api/aircrafts?size=50", ATCC, null);
        assertThat(search.statusCode()).isEqualTo(200);
        assertThat(search.headers().firstValue("X-Partial-Result")).hasValue("true");
        assertThat(search.body()).contains("CS-TVA").doesNotContain("CS-TOA");

        HttpResponse<String> local = send("GET", port1, "/api/aircrafts/CS-TVA", ATCC, null);
        assertThat(local.statusCode()).isEqualTo(200);

        HttpResponse<String> remote = send("GET", port1, "/api/aircrafts/CS-TOA", ATCC, null);
        assertThat(remote.statusCode()).isEqualTo(404);
        assertThat(remote.body()).contains("\"partial\":true");
    }
}
