package pt.isep.sidis.aisafe.airports.api;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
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
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static pt.isep.sidis.aisafe.airports.TestTokens.bearer;

/**
 * Airports em CQRS de ponta a ponta, contra RabbitMQ, PostgreSQL, MongoDB e Redis reais (Testcontainers).
 *
 * <p>Esta instância é a <b>dona 1 de 2</b>: códigos IATA da dona 1 (OPO, LIS, FAO, MAD, LHR, NCE, ...) são executados
 * aqui e respondem 201/200; os da dona 2 (JFK, BCN, ...) ficam na fila {@code airports.commands.2} → 202. As leituras
 * vêm do MongoDB, atualizado pelos eventos que voltam do broker: depois de uma escrita espera-se pela projeção
 * (consistência eventual). Os eventos do Aircraft e do Routes são simulados publicando-os no broker.</p>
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
class AirportApiIntegrationTest {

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

    private static final String NEW_AIRPORT = """
            {"iataCode":"%s","name":"Test Airport","city":"Braga","country":"Portugal","region":"Europe",
             "timezone":"Europe/Lisbon","latitude":41.5,"longitude":-8.4,
             "runways":[{"name":"18/36","length":2000,"orientation":"18"}],
             "facilities":[{"type":"terminal","identifier":"T1","description":"Main"}]}""";

    @Autowired MockMvc mvc;
    @Autowired Partitioner partitioner;
    @Autowired RabbitTemplate rabbitTemplate;
    @Autowired ObjectMapper json;

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String token, String body) {
        return b.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** Repete o pedido até a resposta cumprir a condição (a projeção recebeu o evento). */
    private MvcResult eventually(MockHttpServletRequestBuilder request, Predicate<MvcResult> done) throws Exception {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        while (true) {
            MvcResult r = mvc.perform(request).andReturn();
            if (done.test(r)) return r;
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("Never reached the expected state: " + r.getResponse().getContentAsString());
            }
            Thread.sleep(100);
        }
    }

    private MvcResult eventually(MockHttpServletRequestBuilder request) throws Exception {
        return eventually(request, r -> r.getResponse().getStatus() == 200);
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

    /** Publica um evento de outro serviço, como se fosse ele (o Airports só o conhece pelo broker). */
    private void publishEvent(String type, String aggregateId, long version, Map<String, Object> payload) {
        EventEnvelope e = new EventEnvelope(UUID.randomUUID().toString(), type, 1, aggregateId, version, Instant.now(),
                "test", UUID.randomUUID().toString(), null, json.valueToTree(payload));
        rabbitTemplate.send(MessagingNames.EVENTS_EXCHANGE, type,
                MessageBuilder.withBody(json.writeValueAsBytes(e)).setContentType(MessageProperties.CONTENT_TYPE_JSON).build());
    }

    @Test
    void testKeysHaveTheExpectedOwners() {
        for (String code : new String[]{"OPO", "LIS", "FAO", "MAD", "LHR", "NCE", "ORY", "CDG"}) {
            assertThat(partitioner.ownerOf(code)).as(code).isEqualTo(1);
        }
        for (String code : new String[]{"JFK", "BCN", "AMS"}) {
            assertThat(partitioner.ownerOf(code)).as(code).isEqualTo(2);
        }
    }

    // --- Autenticação / autorização ---

    @Test
    void authenticationAndRoles() throws Exception {
        mvc.perform(get("/api/v1/airports/OPO")).andExpect(status().isUnauthorized());
        mvc.perform(json(post("/api/v1/airports"), ATCC, NEW_AIRPORT.formatted("NCE"))).andExpect(status().isForbidden());
        mvc.perform(json(patch("/api/v1/airports/OPO/status"), TECH, "{\"state\":\"CLOSED\"}")).andExpect(status().isForbidden());
        mvc.perform(get("/internal/airports/OPO").header("Authorization", BO)).andExpect(status().isForbidden());
    }

    // --- Escritas: comando para a dona, leitura na projeção ---

    @Test
    void registerOnTheOwnerThenReadFromTheProjection() throws Exception {
        mvc.perform(json(post("/api/v1/airports"), BO, NEW_AIRPORT.formatted("nce")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/airports/NCE")))
                .andExpect(header().string("X-Command-Owner", "airports-r1"))
                .andExpect(header().exists("X-Command-Id"))
                .andExpect(jsonPath("$.status").value("OPERATIONAL"))
                .andExpect(jsonPath("$.facilities[0].type").value("TERMINAL"))
                .andExpect(jsonPath("$._links.update-status.href").exists());
        MvcResult read = eventually(get("/api/v1/airports/nce").header("Authorization", ATCC));
        assertThat(read.getResponse().getHeader("X-Projection-Version")).isEqualTo("0");
        assertThat(read.getResponse().getContentAsString()).contains("\"length\":2000.0");
    }

    @Test
    void commandForAnOwnerThatIsDownIsAcceptedWith202AndStaysPending() throws Exception {
        MvcResult accepted = mvc.perform(json(post("/api/v1/airports"), BO, NEW_AIRPORT.formatted("BCN")))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", containsString("/api/v1/commands/")))
                .andExpect(header().string("X-Command-Owner", "airports-r2"))
                .andExpect(jsonPath("$.state").value("PENDING"))
                .andReturn();
        mvc.perform(get(accepted.getResponse().getHeader("Location")).header("Authorization", BO))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PENDING"));
        mvc.perform(get("/api/v1/airports/BCN").header("Authorization", BO)).andExpect(status().isNotFound());
    }

    @Test
    void theStatusOfACompletedCommandIsDone() throws Exception {
        MvcResult created = mvc.perform(json(post("/api/v1/airports"), BO, NEW_AIRPORT.formatted("ORY")))
                .andExpect(status().isCreated()).andReturn();
        String commandId = created.getResponse().getHeader("X-Command-Id");
        eventually(get("/api/v1/commands/" + commandId).header("Authorization", BO), bodyContains("\"state\":\"DONE\""));
    }

    @Test
    void registrationErrorsComeBackFromTheOwner() throws Exception {
        eventually(get("/api/v1/airports/OPO").header("Authorization", BO)); // seed da dona 1
        mvc.perform(json(post("/api/v1/airports"), BO, NEW_AIRPORT.formatted("OPO"))).andExpect(status().isConflict());
        mvc.perform(json(post("/api/v1/airports"), BO, NEW_AIRPORT.formatted("XX"))).andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/v1/airports"), BO, NEW_AIRPORT.formatted("CDG").replace("Europe/Lisbon", "Nowhere/City")))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/v1/airports"), BO, NEW_AIRPORT.formatted("CDG")
                        .replace("\"runways\":[{\"name\":\"18/36\",\"length\":2000,\"orientation\":\"18\"}]", "\"runways\":[]")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/airports/ZZZ").header("Authorization", ATCC)).andExpect(status().isNotFound());
    }

    @Test
    void searchServedByTheReadModelIsCaseInsensitiveContains() throws Exception {
        eventually(get("/api/v1/airports/LIS").header("Authorization", ATCC));
        mvc.perform(get("/api/v1/airports?country=portu").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Partial-Result", "false"))
                .andExpect(jsonPath("$._embedded.airports[*].iataCode", hasItem("LIS")));
        mvc.perform(get("/api/v1/airports?city=nowhere").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded").doesNotExist());
    }

    @Test
    void statusTransitionsReachTheProjection() throws Exception {
        eventually(get("/api/v1/airports/FAO").header("Authorization", BO));
        mvc.perform(json(patch("/api/v1/airports/FAO/status"), BO, "{\"state\":\"under_maintenance\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UNDER_MAINTENANCE"));
        mvc.perform(json(patch("/api/v1/airports/FAO/status"), BO, "{\"state\":\"UNDER_MAINTENANCE\"}"))
                .andExpect(status().isConflict());
        mvc.perform(json(patch("/api/v1/airports/FAO/status"), BO, "{\"state\":\"OPEN\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(patch("/api/v1/airports/PDL/status"), BO, "{\"state\":\"CLOSED\"}"))
                .andExpect(status().isNotFound());
        MvcResult read = eventually(get("/api/v1/airports/FAO").header("Authorization", BO), bodyContains("UNDER_MAINTENANCE"));
        assertThat(read.getResponse().getHeader("X-Projection-Version")).isEqualTo("1");
    }

    // --- Cópias locais de outros serviços (substituem o REST do A1) ---

    @Test
    void certificationUsesTheLocalCopyOfAircraftModels() throws Exception {
        eventually(get("/api/v1/airports/MAD").header("Authorization", BO));
        // Sem o evento do Aircraft o modelo não é conhecido → 422
        mvc.perform(json(post("/api/v1/airports/MAD/certifications"), ATCC, "{\"manufacturer\":\"Embraer\",\"modelName\":\"E195-E2\"}"))
                .andExpect(status().isUnprocessableContent());
        publishEvent("aircraft.model.registered", "E195-E2", 0, Map.of("modelName", "E195-E2", "manufacturer", "Embraer",
                "standardCapacity", 132, "fuelCapacity", 16150.0, "maximumRange", 4815.0, "cruisingSpeed", 833.0));
        // Consistência eventual: assim que a cópia local recebe o evento, a certificação é aceite
        eventually(json(post("/api/v1/airports/MAD/certifications"), ATCC, "{\"manufacturer\":\"Embraer\",\"modelName\":\"E195-E2\"}"));
        mvc.perform(json(post("/api/v1/airports/MAD/certifications"), ATCC, "{\"manufacturer\":\"embraer\",\"modelName\":\"E195-E2\"}"))
                .andExpect(status().isConflict()); // já certificado
        mvc.perform(json(post("/api/v1/airports/LHR/certifications"), ATCC, "{\"manufacturer\":\"Boeing\",\"modelName\":\"E195-E2\"}"))
                .andExpect(status().isUnprocessableContent()); // fabricante errado
        eventually(get("/api/v1/airports/MAD").header("Authorization", BO), bodyContains("E195-E2"));
    }

    @Test
    void facilitiesPhotosAndDetails() throws Exception {
        eventually(get("/api/v1/airports/LIS").header("Authorization", BO));
        mvc.perform(json(post("/api/v1/airports/LIS/facilities"), BO, "{\"type\":\"GATE\",\"identifier\":\"B12\"}"))
                .andExpect(status().isOk());
        mvc.perform(json(post("/api/v1/airports/LIS/facilities"), BO, "{\"type\":\"gate\",\"identifier\":\"B12\"}"))
                .andExpect(status().isConflict());
        mvc.perform(json(post("/api/v1/airports/LIS/photos"), BO, "{\"url\":\"https://img/lis.jpg\",\"caption\":\"Terminal 1\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.photos[0].caption").value("Terminal 1"));
        mvc.perform(json(patch("/api/v1/airports/LIS/details"), BO, """
                        {"operatingHours":{"operates24Hours":false,"opens":"06:00","closes":"23:30"},
                         "contacts":[{"type":"email","value":"info@lis.pt"}]}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operatingHours.opens").value("06:00:00"))
                .andExpect(jsonPath("$.contacts[0].type").value("EMAIL"));
        mvc.perform(json(patch("/api/v1/airports/LIS/details"), BO, "{}")).andExpect(status().isBadRequest());
        eventually(get("/api/v1/airports/LIS").header("Authorization", BO), bodyContains("info@lis.pt"));
    }

    @Test
    void busiestAirportsComeFromTheLocalProjectionOfRoutes() throws Exception {
        eventually(get("/api/v1/airports/OPO").header("Authorization", BO));
        eventually(get("/api/v1/airports/LHR").header("Authorization", BO));
        String r1 = UUID.nameUUIDFromBytes("route:LHR-OPO".getBytes()).toString();
        String r2 = UUID.nameUUIDFromBytes("route:LHR-MAD".getBytes()).toString();
        publishEvent("routes.route.created", r1, 0, Map.of("id", r1, "originIata", "LHR", "destinationIata", "OPO", "status", "ACTIVE"));
        publishEvent("routes.route.created", r2, 0, Map.of("id", r2, "originIata", "LHR", "destinationIata", "MAD", "status", "ACTIVE"));
        publishEvent("routes.route.created", r2, 0, Map.of("id", r2, "originIata", "LHR", "destinationIata", "MAD", "status", "ACTIVE")); // duplicado
        eventually(get("/api/v1/airports/statistics/busiest?limit=1").header("Authorization", BO), bodyContains("\"routeCount\":2"));
        mvc.perform(get("/api/v1/airports/statistics/busiest?limit=1").header("Authorization", BO))
                .andExpect(jsonPath("$[0].iataCode").value("LHR"))
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/v1/airports/statistics/busiest?limit=0").header("Authorization", BO)).andExpect(status().isBadRequest());
    }

    @Test
    void groupedByCountryOrRegion() throws Exception {
        eventually(get("/api/v1/airports/LIS").header("Authorization", ATCC));
        mvc.perform(get("/api/v1/airports/grouped?by=country").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].groupKey", hasItem("Portugal")));
        mvc.perform(get("/api/v1/airports/grouped?by=planet").header("Authorization", ATCC)).andExpect(status().isBadRequest());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
