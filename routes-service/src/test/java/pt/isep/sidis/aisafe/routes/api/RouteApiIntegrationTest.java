package pt.isep.sidis.aisafe.routes.api;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AnonymousQueue;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.MessagingNames;
import pt.isep.sidis.aisafe.messaging.commands.Partitioner;
import pt.isep.sidis.aisafe.routes.domain.IataCode;
import pt.isep.sidis.aisafe.routes.domain.RouteId;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pt.isep.sidis.aisafe.routes.TestTokens.bearer;

/**
 * Routes em CQRS de ponta a ponta, contra RabbitMQ, PostgreSQL, MongoDB e Redis reais (Testcontainers).
 *
 * <p>Esta instância é a <b>dona 1 de 2</b>. O id de uma rota é determinístico do par ({@code route:ORIG-DEST}): pares da
 * dona 1 (LIS-OPO, OPO-MAD, MAD-OPO, FAO-MAD, ...) são executados aqui; os da dona 2 (FAO-OPO, LIS-MAD, ...) ficam na
 * fila {@code routes.commands.2} → 202. Os aeroportos e os voos chegam como eventos do Airports e do Flight Ops,
 * simulados publicando-os no broker.</p>
 */
@Testcontainers
@SpringBootTest(properties = {
        "aisafe.messaging.listeners-enabled=true",
        "aisafe.messaging.relay-enabled=true",
        "aisafe.messaging.instance-index=1",
        "aisafe.messaging.instances=2",
        "aisafe.messaging.command-timeout=3s",
        "aisafe.messaging.outbox-poll-interval=100ms"
})
@AutoConfigureMockMvc
class RouteApiIntegrationTest {

    @Container @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:4.1-management");
    @Container @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    @Container @ServiceConnection
    static MongoDBContainer mongo = new MongoDBContainer("mongo:8.0");
    @Container @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    private static final String BO = bearer("backoffice", "BACKOFFICE_OPERATOR");
    private static final String ATCC = bearer("atcc", "ATCC");
    private static final String TECH = bearer("technician", "MAINTENANCE_TECHNICIAN");

    @Autowired MockMvc mvc;
    @Autowired Partitioner partitioner;
    @Autowired RabbitTemplate rabbitTemplate;
    @Autowired RabbitAdmin admin;
    @Autowired ObjectMapper json;

    private static String id(String origin, String destination) {
        return RouteId.forPair(new IataCode(origin), new IataCode(destination)).value();
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String token, String body) {
        return b.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String newRoute(String origin, String destination) {
        return """
                {"originIata":"%s","destinationIata":"%s","estimatedFlightTimeMinutes":75,
                 "minimumRangeKm":1000,"minimumCapacity":120}""".formatted(origin, destination);
    }

    private MvcResult eventually(MockHttpServletRequestBuilder request, Predicate<MvcResult> done) throws Exception {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        while (true) {
            MvcResult r = mvc.perform(request).andReturn();
            if (done.test(r)) return r;
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("Never reached the expected state: " + r.getResponse().getStatus() + " "
                        + r.getResponse().getContentAsString());
            }
            Thread.sleep(100);
        }
    }

    private MvcResult eventually(MockHttpServletRequestBuilder request) throws Exception {
        return eventually(request, r -> r.getResponse().getStatus() == 200);
    }

    private static Predicate<MvcResult> statusIs(int code) {
        return r -> r.getResponse().getStatus() == code;
    }

    private static Predicate<MvcResult> bodyContains(String text) {
        return r -> {
            try {
                return r.getResponse().getStatus() == 200 && r.getResponse().getContentAsString().contains(text);
            } catch (Exception e) {
                return false;
            }
        };
    }

    private void publishEvent(String type, String aggregateId, long version, Map<String, Object> payload) {
        EventEnvelope e = new EventEnvelope(UUID.randomUUID().toString(), type, 1, aggregateId, version, Instant.now(),
                "test", UUID.randomUUID().toString(), null, json.valueToTree(payload));
        rabbitTemplate.send(MessagingNames.EVENTS_EXCHANGE, type,
                MessageBuilder.withBody(json.writeValueAsBytes(e)).setContentType(MessageProperties.CONTENT_TYPE_JSON).build());
    }

    /** O Airports publica um aeroporto (o Routes guarda a cópia local no lado de escrita e o catálogo no de leitura). */
    private void airport(String iata, double lat, double lon, String status, long version) {
        publishEvent("airports.airport.registered", iata, version, Map.of("iataCode", iata, "name", iata + " Airport",
                "latitude", lat, "longitude", lon, "status", status, "change", "REGISTER"));
    }

    private void knownAirports() throws Exception {
        airport("OPO", 41.2481, -8.6814, "OPERATIONAL", 0);
        airport("LIS", 38.7742, -9.1342, "OPERATIONAL", 0);
        airport("FAO", 37.0144, -7.9659, "OPERATIONAL", 0);
        airport("MAD", 40.4936, -3.5668, "OPERATIONAL", 0);
        // o catálogo do lado de leitura já recebeu todos
        eventually(get("/api/v1/routes/by-airport/MAD").header("Authorization", ATCC));
    }

    @Test
    void testKeysHaveTheExpectedOwners() {
        assertThat(id("LIS", "OPO")).isEqualTo("61355009-2d63-3632-8013-2c8e5a3d68a2"); // = contracts/examples
        for (String[] p : new String[][]{{"LIS", "OPO"}, {"OPO", "MAD"}, {"MAD", "OPO"}, {"FAO", "MAD"}, {"OPO", "LHR"}}) {
            assertThat(partitioner.ownerOf(id(p[0], p[1]))).as(p[0] + "-" + p[1]).isEqualTo(1);
        }
        assertThat(partitioner.ownerOf(id("FAO", "OPO"))).isEqualTo(2);
        assertThat(partitioner.ownerOf(id("LIS", "MAD"))).isEqualTo(2);
    }

    @Test
    void authenticationAndRoles() throws Exception {
        mvc.perform(get("/api/v1/routes/" + id("LIS", "OPO"))).andExpect(status().isUnauthorized());
        mvc.perform(json(post("/api/v1/routes"), BO, newRoute("OPO", "MAD"))).andExpect(status().isForbidden());
        mvc.perform(json(post("/api/v1/routes"), TECH, newRoute("OPO", "MAD"))).andExpect(status().isForbidden());
        mvc.perform(get("/internal/routes").header("Authorization", BO)).andExpect(status().isForbidden());
    }

    @Test
    void seedsReachTheReadModelWithDeterministicIds() throws Exception {
        MvcResult r = eventually(get("/api/v1/routes/" + id("LIS", "OPO")).header("Authorization", ATCC));
        assertThat(r.getResponse().getHeader("X-Projection-Version")).isEqualTo("0");
        assertThat(r.getResponse().getContentAsString()).contains("\"originIata\":\"LIS\"").contains("_links");
        mvc.perform(get("/api/v1/routes/not-a-uuid").header("Authorization", ATCC)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/routes/" + UUID.randomUUID()).header("Authorization", ATCC)).andExpect(status().isNotFound());
    }

    @Test
    void createOnTheOwnerWithTheLocalCopyOfAirportsAndPublishTheContractEvent() throws Exception {
        var q = new AnonymousQueue();
        admin.declareQueue(q);
        admin.declareBinding(BindingBuilder.bind(q).to(new TopicExchange(MessagingNames.EVENTS_EXCHANGE)).with("routes.route.created"));
        knownAirports();

        mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("opo", "MAD")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/routes/" + id("OPO", "MAD"))))
                .andExpect(header().string("X-Command-Owner", "routes-r1"))
                .andExpect(jsonPath("$.id").value(id("OPO", "MAD")))
                .andExpect(jsonPath("$.distanceKm").value(438.1))
                .andExpect(jsonPath("$._links.update.href").exists());
        eventually(get("/api/v1/routes/" + id("OPO", "MAD")).header("Authorization", ATCC));

        // O evento publicado leva os campos do contrato (docs/Eventos.md) que o Flight Ops, o Aircraft e o Airports leem
        JsonNode payload = null;
        Instant deadline = Instant.now().plusSeconds(15);
        while (payload == null && Instant.now().isBefore(deadline)) {
            Message m = rabbitTemplate.receive(q.getName());
            if (m == null) { Thread.sleep(100); continue; }
            EventEnvelope e = json.readValue(m.getBody(), EventEnvelope.class);
            if (e.aggregateId().equals(id("OPO", "MAD"))) payload = e.payload();
        }
        assertThat(payload).isNotNull();
        for (String field : new String[]{"id", "originIata", "destinationIata", "distanceKm", "estimatedFlightTimeMinutes",
                "minimumRangeKm", "minimumCapacity", "status"}) {
            assertThat(payload.has(field)).as(field).isTrue();
        }
        assertThat(payload.get("status").asString()).isEqualTo("ACTIVE");
    }

    @Test
    void createErrorsComeBackFromTheOwner() throws Exception {
        knownAirports();
        eventually(get("/api/v1/routes/" + id("LIS", "OPO")).header("Authorization", ATCC)); // seed da dona 1
        mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("LIS", "OPO"))).andExpect(status().isConflict());
        mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("OPO", "OPO"))).andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("OPO", "XX"))).andExpect(status().isBadRequest());
        // LHR ainda não chegou à cópia local → regra de negócio (422)
        mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("OPO", "LHR"))).andExpect(status().isUnprocessableContent());
        // depois de o Airports publicar o LHR, o mesmo pedido é aceite (consistência eventual)
        airport("LHR", 51.47, -0.4543, "OPERATIONAL", 0);
        eventually(json(post("/api/v1/routes"), ATCC, newRoute("OPO", "LHR")), statusIs(201));
    }

    @Test
    void aClosedAirportReachesTheLocalCopyAndBlocksNewRoutes() throws Exception {
        knownAirports();
        assertThat(partitioner.ownerOf(id("OPO", "ORY"))).isEqualTo(1);
        airport("ORY", 48.7262, 2.3652, "CLOSED", 1);       // versão 1 → fechado
        airport("ORY", 48.7262, 2.3652, "OPERATIONAL", 0);  // versão 0 chega atrasada → ignorada (não regride)
        eventually(get("/api/v1/routes/by-airport/ORY").header("Authorization", ATCC));
        Thread.sleep(500);
        mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("OPO", "ORY")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.detail", containsString("not operational")));
    }

    @Test
    void commandForAnOwnerThatIsDownIsAcceptedWith202() throws Exception {
        MvcResult accepted = mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("FAO", "OPO")))
                .andExpect(status().isAccepted())
                .andExpect(header().string("X-Command-Owner", "routes-r2"))
                .andExpect(jsonPath("$.state").value("PENDING"))
                .andReturn();
        mvc.perform(get(accepted.getResponse().getHeader("Location")).header("Authorization", ATCC))
                .andExpect(status().isOk()).andExpect(jsonPath("$.state").value("PENDING"));
    }

    @Test
    void updateDeactivateAndHistory() throws Exception {
        knownAirports();
        airport("ZRH", 47.4647, 8.5492, "OPERATIONAL", 0);
        eventually(json(post("/api/v1/routes"), ATCC, newRoute("OPO", "ZRH")), statusIs(201));
        String path = "/api/v1/routes/" + id("OPO", "ZRH");

        mvc.perform(json(patch(path), BO, "{\"minimumRangeKm\":1500,\"estimatedFlightTimeMinutes\":80}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.minimumRangeKm").value(1500.0));
        mvc.perform(json(patch(path), ATCC, "{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"));
        mvc.perform(json(patch(path), ATCC, "{\"status\":\"INACTIVE\"}")).andExpect(status().isConflict());
        mvc.perform(json(patch(path), ATCC, "{}")).andExpect(status().isBadRequest());
        mvc.perform(json(patch("/api/v1/routes/" + UUID.randomUUID()), ATCC, "{\"status\":\"INACTIVE\"}"));

        MvcResult history = eventually(get(path + "/history").header("Authorization", ATCC), bodyContains("\"newStatus\":\"INACTIVE\""));
        JsonNode h = json.readTree(history.getResponse().getContentAsString());
        assertThat(h.size()).isEqualTo(3);
        assertThat(h.get(1).get("previousMinimumRangeKm").asDouble()).isEqualTo(1000.0);
        assertThat(h.get(1).get("newMinimumRangeKm").asDouble()).isEqualTo(1500.0);
    }

    @Test
    void searchAndRoutesByAirport() throws Exception {
        knownAirports();
        eventually(get("/api/v1/routes/search?origin=LIS").header("Authorization", ATCC), bodyContains("FAO"));
        mvc.perform(get("/api/v1/routes/search?origin=LIS").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded.routes[*].destinationIata", hasItems("FAO", "OPO")));
        mvc.perform(get("/api/v1/routes/by-airport/OPO").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded.routes[*].originIata", hasItem("LIS")));
        mvc.perform(get("/api/v1/routes/by-airport/ZZZ").header("Authorization", ATCC)).andExpect(status().isNotFound());
    }

    @Test
    void popularityComesFromTheLocalProjectionOfFlights() throws Exception {
        String lisOpo = id("LIS", "OPO");
        eventually(get("/api/v1/routes/" + lisOpo).header("Authorization", ATCC));
        for (String status : new String[]{"SCHEDULED", "DELAYED", "CANCELED"}) {
            String flight = UUID.randomUUID().toString();
            publishEvent("flightops.flight.scheduled", flight, 0, Map.of("id", flight, "routeId", lisOpo,
                    "aircraftRegistration", "CS-TVA", "status", status));
        }
        eventually(get("/api/v1/routes/active?sortBy=popularity").header("Authorization", ATCC), bodyContains("\"usageCount\":2"));
        mvc.perform(get("/api/v1/routes/active?sortBy=popularity").header("Authorization", ATCC))
                .andExpect(jsonPath("$[0].id").value(lisOpo))
                .andExpect(jsonPath("$[0].usageCount").value(2));   // o cancelado não conta
        mvc.perform(get("/api/v1/routes/active?sortBy=distance").header("Authorization", ATCC))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].usageCount").doesNotExist());
        mvc.perform(get("/api/v1/routes/active?sortBy=price").header("Authorization", ATCC)).andExpect(status().isBadRequest());
    }

    @Test
    void networkDistanceAlternativesAndStatistics() throws Exception {
        knownAirports();
        mvc.perform(json(post("/api/v1/routes"), ATCC, newRoute("FAO", "MAD")));   // pode já existir (409)
        eventually(get("/api/v1/routes/" + id("FAO", "MAD")).header("Authorization", ATCC));
        eventually(get("/api/v1/routes/" + id("LIS", "FAO")).header("Authorization", ATCC));
        mvc.perform(get("/api/v1/routes/network/total-distance").header("Authorization", ATCC))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalDistanceKm").exists());
        // LIS → MAD não tem rota direta ativa nesta instância (LIS-MAD é da dona 2): LIS → FAO → MAD
        MvcResult alt = eventually(get("/api/v1/routes/alternatives?origin=LIS&destination=MAD").header("Authorization", ATCC),
                bodyContains("numberOfStops"));
        assertThat(alt.getResponse().getContentAsString()).contains("\"numberOfStops\":1");
        mvc.perform(get("/api/v1/routes/alternatives?origin=LIS&destination=ZZZ").header("Authorization", ATCC))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/routes/compatible?range=6100&capacity=150").header("Authorization", BO))
                .andExpect(status().isOk()).andExpect(jsonPath("$[*].originIata", hasItem("LIS")));
        mvc.perform(get("/api/v1/routes/compatible?range=100&capacity=50").header("Authorization", BO))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/v1/routes/stats/by-airport").header("Authorization", BO)).andExpect(status().isOk());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
