package pt.isep.sidis.aisafe.aircraft.api;

import org.junit.jupiter.api.Test;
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
import org.springframework.amqp.core.AnonymousQueue;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.MessagingNames;
import pt.isep.sidis.aisafe.messaging.commands.Partitioner;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.UUID;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pt.isep.sidis.aisafe.aircraft.TestTokens.bearer;

/**
 * Aircraft em CQRS de ponta a ponta, contra RabbitMQ, PostgreSQL, MongoDB e Redis reais (Testcontainers).
 *
 * <p>Esta instância é a <b>dona 1 de 2</b>. Chaves da dona 1 (ex. CS-TST, A320) são executadas aqui e respondem
 * 201/200; chaves da dona 2 (ex. CS-NEW) ficam na fila {@code aircraft.commands.2} → 202. As leituras vêm do
 * MongoDB, atualizado pelos eventos que voltam do broker: depois de uma escrita espera-se pela projeção
 * (consistência eventual).</p>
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
class AircraftApiIntegrationTest {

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

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String token, String body) {
        return b.header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String aircraft(String reg, String model, String date, int seats) {
        return """
                {"registrationNumber":"%s","modelName":"%s","manufacturingDate":"%s","seatingCapacity":%d}"""
                .formatted(reg, model, date, seats);
    }

    /** Espera até o GET devolver 200 (a projeção recebeu o evento). */
    private MvcResult eventually(MockHttpServletRequestBuilder request) throws Exception {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        while (true) {
            MvcResult r = mvc.perform(request).andReturn();
            if (r.getResponse().getStatus() == 200) return r;
            if (Instant.now().isAfter(deadline)) throw new AssertionError("Projection never served " + request);
            Thread.sleep(100);
        }
    }

    @Test
    void testKeysHaveTheExpectedOwners() {
        assertThat(partitioner.ownerOf("CS-TST")).isEqualTo(1);
        assertThat(partitioner.ownerOf("CS-TQR")).isEqualTo(1);
        assertThat(partitioner.ownerOf("CS-TVA")).isEqualTo(1);
        assertThat(partitioner.ownerOf("CS-NEW")).isEqualTo(2);
        assertThat(partitioner.ownerOf("E175")).isEqualTo(1);
        assertThat(partitioner.ownerOf("787-9")).isEqualTo(1);
    }

    // --- Autenticação / autorização ---

    @Test
    void requestsWithoutTokenAre401() throws Exception {
        mvc.perform(get("/api/v1/aircrafts/CS-TVA")).andExpect(status().isUnauthorized());
    }

    @Test
    void expiredOrForgedTokensAre401() throws Exception {
        String expired = "Bearer " + pt.isep.sidis.aisafe.aircraft.TestTokens.token("atcc", "ATCC",
                pt.isep.sidis.aisafe.aircraft.TestTokens.SECRET, Instant.now().minusSeconds(10));
        String forged = "Bearer " + pt.isep.sidis.aisafe.aircraft.TestTokens.token("atcc", "ATCC",
                "another-secret-that-is-at-least-32-bytes-long!!", Instant.now().plusSeconds(60));
        mvc.perform(get("/api/v1/aircrafts/CS-TVA").header("Authorization", expired)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/aircrafts/CS-TVA").header("Authorization", forged)).andExpect(status().isUnauthorized());
    }

    @Test
    void wrongRoleIs403AndTheInternalApiOfA1IsGone() throws Exception {
        mvc.perform(json(post("/api/v1/aircraft-models"), TECH, "{}")).andExpect(status().isForbidden());
        mvc.perform(json(patch("/api/v1/aircrafts/CS-TVA/status"), TECH, "{\"status\":\"INACTIVE\",\"version\":0}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/internal/aircrafts/CS-TVA").header("Authorization", BO)).andExpect(status().isForbidden());
    }

    // --- Modelos ---

    @Test
    void createModelIsExecutedByItsOwnerAndReachesTheReadModel() throws Exception {
        mvc.perform(json(post("/api/v1/aircraft-models"), BO, """
                        {"manufacturer":"boeing","modelName":"787-9","standardCapacity":290,
                         "fuelCapacity":126206,"maximumRange":14140,"cruisingSpeed":903,"image":"https://img/787.png"}"""))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/aircraft-models/787-9")))
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(header().string("X-Command-Owner", "aircraft-r1"))
                .andExpect(header().exists("X-Command-Id"))
                .andExpect(jsonPath("$.manufacturer").value("Boeing"))
                .andExpect(jsonPath("$._links.self.href").exists());
        eventually(get("/api/v1/aircraft-models/787-9").header("Authorization", ATCC));
    }

    @Test
    void duplicateModelIs409AndInvalidModelIs400() throws Exception {
        eventually(get("/api/v1/aircraft-models/A320").header("Authorization", ATCC)); // seed da dona 1
        mvc.perform(json(post("/api/v1/aircraft-models"), BO, """
                        {"manufacturer":"Airbus","modelName":"A320","standardCapacity":150,
                         "fuelCapacity":24000,"maximumRange":6100,"cruisingSpeed":840}"""))
                .andExpect(status().isConflict());
        mvc.perform(json(post("/api/v1/aircraft-models"), BO, """
                        {"manufacturer":"Airbus","modelName":"A999","standardCapacity":-1,
                         "fuelCapacity":200,"maximumRange":1200,"cruisingSpeed":200}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("standardCapacity")));
    }

    @Test
    void updateSpecificationsUsesIfMatchForOptimisticLocking() throws Exception {
        mvc.perform(json(post("/api/v1/aircraft-models"), BO, """
                        {"manufacturer":"Embraer","modelName":"E175","standardCapacity":76,
                         "fuelCapacity":9400,"maximumRange":4074,"cruisingSpeed":829}"""))
                .andExpect(status().isCreated());
        String specs = """
                {"standardCapacity":80,"fuelCapacity":9400,"maximumRange":4100,"cruisingSpeed":829}""";
        mvc.perform(json(patch("/api/v1/aircraft-models/E175/specifications"), BO, specs).header("If-Match", "\"1\""))
                .andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\""))
                .andExpect(jsonPath("$.standardCapacity").value(80));
        mvc.perform(json(patch("/api/v1/aircraft-models/E175/specifications"), BO, specs).header("If-Match", "\"1\""))
                .andExpect(status().isConflict());
        mvc.perform(json(patch("/api/v1/aircraft-models/E175/specifications"), BO, specs))
                .andExpect(status().isBadRequest());
    }

    @Test
    void listAndGetModels() throws Exception {
        eventually(get("/api/v1/aircraft-models/737-800").header("Authorization", ATCC));
        mvc.perform(get("/api/v1/aircraft-models").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded.aircraftModels[*].modelName", hasItem("737-800")));
        mvc.perform(get("/api/v1/aircraft-models/NOPE").header("Authorization", ATCC)).andExpect(status().isNotFound());
    }

    // --- Aeronaves ---

    @Test
    void registerOnTheOwnerThenReadFromTheProjection() throws Exception {
        mvc.perform(json(post("/api/v1/aircrafts"), ATCC, aircraft("cs-tqr", "A320", "2021-04-01", 168)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/aircrafts/CS-TQR")))
                .andExpect(header().string("X-Command-Owner", "aircraft-r1"))
                .andExpect(jsonPath("$.status").value("AVAILABLE"))
                .andExpect(jsonPath("$._links.aircraft-model.href", containsString("/api/v1/aircraft-models/A320")));
        MvcResult read = eventually(get("/api/v1/aircrafts/CS-TQR").header("Authorization", BO));
        assertThat(read.getResponse().getHeader("X-Projection-Version")).isEqualTo("0");
        assertThat(read.getResponse().getContentAsString()).contains("\"seatingCapacity\":168");
    }

    @Test
    void commandForAnOwnerThatIsDownIsAcceptedWith202AndStaysPending() throws Exception {
        MvcResult accepted = mvc.perform(json(post("/api/v1/aircrafts"), ATCC, aircraft("CS-NEW", "A320", "2021-04-01", 150)))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", containsString("/api/v1/commands/")))
                .andExpect(header().string("X-Command-Owner", "aircraft-r2"))
                .andExpect(jsonPath("$.state").value("PENDING"))
                .andReturn();
        String status = accepted.getResponse().getHeader("Location");
        mvc.perform(get(status).header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("PENDING"));
    }

    @Test
    void theStatusOfACompletedCommandIsDone() throws Exception {
        MvcResult created = mvc.perform(json(post("/api/v1/aircrafts"), ATCC, aircraft("CS-PNE", "A320", "2020-01-01", 150)))
                .andExpect(status().isCreated()).andReturn();
        String commandId = created.getResponse().getHeader("X-Command-Id");
        MvcResult status = eventually(get("/api/v1/commands/" + commandId).header("Authorization", ATCC));
        assertThat(status.getResponse().getContentAsString()).contains("\"state\":\"DONE\"").contains("CS-PNE");
        mvc.perform(get("/api/v1/commands/unknown").header("Authorization", ATCC)).andExpect(status().isNotFound());
    }

    @Test
    void registrationErrorsComeBackFromTheOwner() throws Exception {
        eventually(get("/api/v1/aircrafts/CS-TVA").header("Authorization", BO)); // seed da dona 1
        mvc.perform(json(post("/api/v1/aircrafts"), BO, aircraft("CS-TVA", "A320", "2021-04-01", 150)))
                .andExpect(status().isConflict());
        mvc.perform(json(post("/api/v1/aircrafts"), BO, aircraft("BAD", "A320", "2021-04-01", 150)))
                .andExpect(status().isBadRequest());
        mvc.perform(json(post("/api/v1/aircrafts"), BO, aircraft("CS-ABD", "Concorde", "2021-04-01", 100)))
                .andExpect(status().isNotFound());
        mvc.perform(json(post("/api/v1/aircrafts"), BO, aircraft("CS-XYZ", "A320", "2999-01-01", 100)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void searchServedByTheReadModel() throws Exception {
        eventually(get("/api/v1/aircrafts/CS-TNA").header("Authorization", ATCC));
        mvc.perform(get("/api/v1/aircrafts?model=737-800&size=1").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$._embedded.aircrafts[0].registrationNumber").value("CS-TVA"));
        mvc.perform(get("/api/v1/aircrafts?year=2018").header("Authorization", ATCC))
                .andExpect(jsonPath("$._embedded.aircrafts[*].registrationNumber", hasItem("CS-TNA")));
        mvc.perform(get("/api/v1/aircrafts?status=FLYING").header("Authorization", ATCC)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/aircrafts?size=1000").header("Authorization", ATCC)).andExpect(status().isBadRequest());
    }

    @Test
    void statusUpdateWithOptimisticLocking() throws Exception {
        mvc.perform(json(post("/api/v1/aircrafts"), BO, aircraft("CS-TST", "A320", "2021-04-01", 150)))
                .andExpect(status().isCreated());
        mvc.perform(json(patch("/api/v1/aircrafts/CS-TST/status"), ATCC, "{\"status\":\"UNDER_MAINTENANCE\",\"version\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNDER_MAINTENANCE"))
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(json(patch("/api/v1/aircrafts/CS-TST/status"), ATCC, "{\"status\":\"AVAILABLE\",\"version\":0}"))
                .andExpect(status().isConflict());
        mvc.perform(json(patch("/api/v1/aircrafts/CS-TST/status"), ATCC, "{\"status\":\"BROKEN\",\"version\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(json(patch("/api/v1/aircrafts/CS-ABD/status"), ATCC, "{\"status\":\"INACTIVE\",\"version\":0}"))
                .andExpect(status().isNotFound());
        // a projeção acaba por mostrar a versão 1
        Instant deadline = Instant.now().plusSeconds(15);
        String body;
        do {
            body = mvc.perform(get("/api/v1/aircrafts/CS-TST/status").header("Authorization", ATCC)).andReturn()
                    .getResponse().getContentAsString();
            if (body.contains("UNDER_MAINTENANCE")) break;
            Thread.sleep(100);
        } while (Instant.now().isBefore(deadline));
        assertThat(body).contains("UNDER_MAINTENANCE").contains("\"assignableToFlights\":false");
    }

    @Test
    void reportsAndHealth() throws Exception {
        eventually(get("/api/v1/aircrafts/CS-TVA").header("Authorization", ATCC));
        mvc.perform(get("/api/v1/aircrafts/CS-TVA/compatible-routes").header("Authorization", ATCC)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/aircrafts/operational-hours").header("Authorization", ATCC)).andExpect(status().isOk());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    // --- Saga com o Maintenance (participante do lado do Aircraft) ---

    private String observeAircraftSagaEvents() {
        var q = new AnonymousQueue();
        admin.declareQueue(q);
        admin.declareBinding(BindingBuilder.bind(q).to(new TopicExchange(MessagingNames.EVENTS_EXCHANGE)).with("aircraft.aircraft.#"));
        return q.getName();
    }

    /** Publica um evento como se fosse o Maintenance. */
    private void publishAsMaintenance(String type, String recordId, String registration) {
        EventEnvelope e = new EventEnvelope(UUID.randomUUID().toString(), "maintenance.record." + type, 1, recordId, 0,
                Instant.now(), "maintenance-r1", UUID.randomUUID().toString(), null,
                json.valueToTree(Map.of("id", recordId, "aircraftRegistration", registration, "status", type.toUpperCase())));
        Message m = MessageBuilder.withBody(json.writeValueAsBytes(e)).setContentType(MessageProperties.CONTENT_TYPE_JSON).build();
        rabbitTemplate.send(MessagingNames.EVENTS_EXCHANGE, e.eventType(), m);
    }

    private boolean sagaEventSeen(String queue, String type, String recordId) {
        Instant deadline = Instant.now().plusSeconds(15);
        while (Instant.now().isBefore(deadline)) {
            Message m = rabbitTemplate.receive(queue);
            if (m == null) {
                try { Thread.sleep(100); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                continue;
            }
            EventEnvelope e = json.readValue(m.getBody(), EventEnvelope.class);
            if (e.eventType().equals(type) && recordId.equals(e.payload().path("maintenanceRecordId").asString(null))) return true;
        }
        return false;
    }

    private String statusOf(String reg) throws Exception {
        return json.readTree(mvc.perform(get("/api/v1/aircrafts/" + reg + "/status").header("Authorization", ATCC))
                .andReturn().getResponse().getContentAsString()).path("status").asString("");
    }

    private void awaitStatus(String reg, String expected) throws Exception {
        Instant deadline = Instant.now().plusSeconds(15);
        while (!expected.equals(statusOf(reg))) {
            if (Instant.now().isAfter(deadline)) throw new AssertionError(reg + " never became " + expected + " (is " + statusOf(reg) + ")");
            Thread.sleep(100);
        }
    }

    @Test
    void sagaPutsTheAircraftUnderMaintenanceAndReleasesItWhenTheLastHoldEnds() throws Exception {
        assertThat(partitioner.ownerOf("CS-MNT")).isEqualTo(1);
        String queue = observeAircraftSagaEvents();
        mvc.perform(json(post("/api/v1/aircrafts"), BO, aircraft("CS-MNT", "A320", "2020-01-01", 150))).andExpect(status().isCreated());
        String first = UUID.randomUUID().toString();
        String second = UUID.randomUUID().toString();

        publishAsMaintenance("requested", first, "CS-MNT");
        assertThat(sagaEventSeen(queue, "aircraft.aircraft.maintenance-started", first)).isTrue();
        awaitStatus("CS-MNT", "UNDER_MAINTENANCE");

        publishAsMaintenance("requested", second, "CS-MNT");          // segunda manutenção ao mesmo tempo
        assertThat(sagaEventSeen(queue, "aircraft.aircraft.maintenance-started", second)).isTrue();
        publishAsMaintenance("completed", first, "CS-MNT");           // ainda há um hold → continua em manutenção
        Thread.sleep(1000);
        assertThat(statusOf("CS-MNT")).isEqualTo("UNDER_MAINTENANCE");
        publishAsMaintenance("cancelled", second, "CS-MNT");          // último hold → AVAILABLE
        assertThat(sagaEventSeen(queue, "aircraft.aircraft.released", second)).isTrue();
        awaitStatus("CS-MNT", "AVAILABLE");
    }

    @Test
    void sagaRejectsMaintenanceForAnAircraftInFlight() throws Exception {
        assertThat(partitioner.ownerOf("CS-MNB")).isEqualTo(1);
        String queue = observeAircraftSagaEvents();
        mvc.perform(json(post("/api/v1/aircrafts"), BO, """
                        {"registrationNumber":"CS-MNB","modelName":"A320","manufacturingDate":"2020-01-01","seatingCapacity":150,"status":"IN_FLIGHT"}"""))
                .andExpect(status().isCreated());
        String record = UUID.randomUUID().toString();
        publishAsMaintenance("requested", record, "CS-MNB");
        assertThat(sagaEventSeen(queue, "aircraft.aircraft.maintenance-rejected", record)).isTrue();
        Thread.sleep(500);
        assertThat(statusOf("CS-MNB")).isEqualTo("IN_FLIGHT");
    }

    // --- Projeções de outros contextos e /api/v2/unicorns ---

    private void publishEvent(String type, String aggregateId, long version, Map<String, Object> payload) {
        EventEnvelope e = new EventEnvelope(UUID.randomUUID().toString(), type, 1, aggregateId, version, Instant.now(),
                "test", UUID.randomUUID().toString(), null, json.valueToTree(payload));
        rabbitTemplate.send(MessagingNames.EVENTS_EXCHANGE, type,
                MessageBuilder.withBody(json.writeValueAsBytes(e)).setContentType(MessageProperties.CONTENT_TYPE_JSON).build());
    }

    private tools.jackson.databind.JsonNode unicornOf(String body, String reg) {
        for (var u : json.readTree(body).get("unicorns")) {
            if (u.get("registrationNumber").asString().equals(reg)) return u;
        }
        return null;
    }

    @Test
    void unicornsJoinThreeContextsAreTimeDependentAndCachedInRedis() throws Exception {
        assertThat(partitioner.ownerOf("CS-MND")).isEqualTo(1);
        mvc.perform(json(post("/api/v1/aircrafts"), BO, aircraft("CS-MND", "A320", "2020-01-01", 150))).andExpect(status().isCreated());
        eventually(get("/api/v1/aircrafts/CS-MND").header("Authorization", ATCC));
        java.time.LocalDateTime now = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
        for (int h : new int[]{2, 4, 6}) {   // 3 voos nas próximas 24 h → TIRED
            java.time.LocalDateTime dep = now.plusHours(h);
            String id = UUID.randomUUID().toString();
            publishEvent("flightops.flight.scheduled", id, 0, Map.of("id", id, "aircraftRegistration", "CS-MND",
                    "aircraftModel", "A320", "date", dep.toLocalDate().toString(),
                    "time", dep.toLocalTime().withNano(0).toString(), "estimatedFlightTimeMinutes", 60, "status", "SCHEDULED"));
        }
        String rec = UUID.randomUUID().toString();   // manutenção concluída hoje → não está vencida
        publishEvent("maintenance.record.completed", rec, 2, Map.of("id", rec, "aircraftRegistration", "CS-MND",
                "status", "COMPLETED", "completionDate", java.time.LocalDate.now().toString()));

        Instant deadline = Instant.now().plusSeconds(15);
        tools.jackson.databind.JsonNode mnd;
        MvcResult r;
        do {
            Thread.sleep(300);
            r = mvc.perform(get("/api/v2/unicorns").header("Authorization", ATCC)).andExpect(status().isOk()).andReturn();
            mnd = unicornOf(r.getResponse().getContentAsString(), "CS-MND");
        } while ((mnd == null || !"TIRED".equals(mnd.get("mood").asString())) && Instant.now().isBefore(deadline));
        assertThat(mnd.get("mood").asString()).isEqualTo("TIRED");
        assertThat(mnd.get("flightsNext24h").asInt()).isEqualTo(3);
        assertThat(mnd.get("emoji").asString()).isEqualTo("🥱");
        String body = r.getResponse().getContentAsString();
        assertThat(unicornOf(body, "CS-TNA").get("mood").asString()).isEqualTo("GRUMPY");  // seed UNDER_MAINTENANCE
        assertThat(json.readTree(body).get("computedAt")).isNotNull();

        // segunda chamada: da cache do Redis; um evento novo invalida-a
        mvc.perform(get("/api/v2/unicorns").header("Authorization", ATCC)).andExpect(header().string("X-Cache", "HIT"));
        String rec2 = UUID.randomUUID().toString();
        publishEvent("maintenance.record.requested", rec2, 0, Map.of("id", rec2, "aircraftRegistration", "CS-MND", "status", "REQUESTED"));
        Thread.sleep(1500);
        mvc.perform(get("/api/v2/unicorns").header("Authorization", ATCC)).andExpect(header().string("X-Cache", "MISS"));
        mvc.perform(get("/api/v2/unicorns").header("Authorization", TECH)).andExpect(status().isForbidden());

        // as mesmas projeções alimentam US206 (horas de operação)
        MvcResult hours = mvc.perform(get("/api/v1/aircrafts/operational-hours?size=100").header("Authorization", ATCC)).andReturn();
        assertThat(hours.getResponse().getContentAsString()).contains("CS-MND");
    }

    @Test
    void compatibleRoutesComeFromTheRoutesProjection() throws Exception {
        String route = UUID.randomUUID().toString();
        publishEvent("routes.route.created", route, 0, Map.of("id", route, "originIata", "LIS", "destinationIata", "OPO",
                "distanceKm", 274.1, "estimatedFlightTimeMinutes", 55, "minimumRangeKm", 1000.0, "minimumCapacity", 120,
                "status", "ACTIVE"));
        eventually(get("/api/v1/aircrafts/CS-TVA").header("Authorization", ATCC));
        Instant deadline = Instant.now().plusSeconds(15);
        String body;
        do {
            Thread.sleep(200);
            body = mvc.perform(get("/api/v1/aircrafts/CS-TVA/compatible-routes").header("Authorization", ATCC))
                    .andReturn().getResponse().getContentAsString();
        } while (!body.contains(route) && Instant.now().isBefore(deadline));
        assertThat(body).contains(route);
    }
}
