package pt.isep.sidis.aisafe.maintenance.api;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AnonymousQueue;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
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
import pt.isep.sidis.aisafe.maintenance.domain.MaintenanceTemplate;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.MessagingNames;
import pt.isep.sidis.aisafe.messaging.commands.Partitioner;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pt.isep.sidis.aisafe.maintenance.TestTokens.bearer;

/**
 * Maintenance com Event Sourcing e a Saga por coreografia, contra RabbitMQ, PostgreSQL, MongoDB e Redis reais.
 * Esta instância é a dona 1 de 2. O Aircraft é <b>simulado</b>: o teste publica no {@code aisafe.events} os eventos
 * que ele publicaria (aeronave registada, manutenção aceite/recusada) e observa os que o Maintenance publica.
 */
@Testcontainers
@SpringBootTest(properties = {
        "aisafe.messaging.listeners-enabled=true",
        "aisafe.messaging.relay-enabled=true",
        "aisafe.messaging.instance-index=1",
        "aisafe.messaging.instances=2",
        "aisafe.messaging.command-timeout=3s",
        "aisafe.messaging.outbox-poll-interval=100ms",
        "aisafe.maintenance.saga-timeout=2s"
})
@AutoConfigureMockMvc
class MaintenanceSagaIntegrationTest {

    @Container @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:4.1-management");
    @Container @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    @Container @ServiceConnection
    static MongoDBContainer mongo = new MongoDBContainer("mongo:8.0");
    @Container @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    private static final String TECH = bearer("tech", "MAINTENANCE_TECHNICIAN");
    private static final String SUPERVISOR = bearer("supervisor", "MAINTENANCE_SUPERVISOR");
    private static final String ATCC = bearer("atcc", "ATCC");
    private static final String A_CHECK = MaintenanceTemplate.idFor("A-Check");

    @Autowired MockMvc mvc;
    @Autowired RabbitTemplate rabbitTemplate;
    @Autowired RabbitAdmin admin;
    @Autowired ObjectMapper json;
    @Autowired Partitioner partitioner;

    /** Eventos publicados pelo Maintenance (fila de observação ligada a maintenance.record.#). */
    private static final List<EventEnvelope> published = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static String observer;

    @BeforeAll
    static void noop() {}

    // ------------------------------------------------------------------------------------------------ ajudas

    private void observe() {
        if (observer != null) return;
        Queue q = new AnonymousQueue();
        admin.declareQueue(q);
        admin.declareBinding(BindingBuilder.bind(q).to(new TopicExchange(MessagingNames.EVENTS_EXCHANGE)).with("maintenance.record.#"));
        observer = q.getName();
    }

    private List<EventEnvelope> drainObserved() {
        Message m;
        while ((m = rabbitTemplate.receive(observer)) != null) {
            published.add(json.readValue(m.getBody(), EventEnvelope.class));
        }
        return new ArrayList<>(published);
    }

    /** Publica um evento como se fosse o Aircraft. */
    private String publishAsAircraft(String type, String registration, long version, Map<String, Object> payload) {
        String eventId = UUID.randomUUID().toString();
        EventEnvelope e = new EventEnvelope(eventId, type, 1, registration, version, Instant.now(), "aircraft-r1",
                UUID.randomUUID().toString(), null, json.valueToTree(payload));
        Message msg = MessageBuilder.withBody(json.writeValueAsBytes(e)).setContentType(MessageProperties.CONTENT_TYPE_JSON).build();
        rabbitTemplate.send(MessagingNames.EVENTS_EXCHANGE, type, msg);
        return eventId;
    }

    private void aircraftExists(String reg, String status, long version) throws Exception {
        publishAsAircraft("aircraft.aircraft.registered", reg, version,
                Map.of("registrationNumber", reg, "modelName", "A320", "manufacturer", "Airbus", "status", status));
        eventually(get("/api/v1/maintenance-records/aircraft/" + reg).header("Authorization", SUPERVISOR), r -> true);
    }

    private static String regOwnedBy1(Partitioner p) {
        for (int i = 0; ; i++) {
            String reg = "CS-" + (char) ('A' + i % 26) + (char) ('A' + (i / 26) % 26) + "Z";
            if (p.ownerOf(reg) == 1) return reg;
        }
    }

    private MvcResult eventually(MockHttpServletRequestBuilder request, Predicate<String> body) throws Exception {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(20));
        while (true) {
            MvcResult r = mvc.perform(request).andReturn();
            if (r.getResponse().getStatus() == 200 && body.test(r.getResponse().getContentAsString())) return r;
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("Timed out: " + r.getResponse().getStatus() + " " + r.getResponse().getContentAsString());
            }
            Thread.sleep(150);
        }
    }

    private String open(String reg) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/maintenance-records").header("Authorization", TECH)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"aircraftRegistration":"%s","templateId":"%s","description":"A-Check","startDate":"2026-11-17",
                                 "expectedDurationMinutes":480,"componentCategory":"AIRFRAME"}""".formatted(reg, A_CHECK)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REQUESTED"))
                .andExpect(header().string("X-Command-Owner", "maintenance-r1"))
                .andReturn();
        return json.readTree(r.getResponse().getContentAsString()).get("id").asString();
    }

    private JsonNode record(String id) throws Exception {
        return json.readTree(mvc.perform(get("/api/v1/maintenance-records/" + id).header("Authorization", TECH))
                .andReturn().getResponse().getContentAsString());
    }

    // ------------------------------------------------------------------------------------------------ testes

    @Test
    void acceptedSagaThenCompletionWithFullHistoryAndTemporalQuery() throws Exception {
        observe();
        String reg = regOwnedBy1(partitioner);
        aircraftExists(reg, "AVAILABLE", 0);
        String id = open(reg);

        // O Maintenance publicou maintenance.record.requested (início da Saga)
        Instant deadline = Instant.now().plusSeconds(10);
        while (drainObserved().stream().noneMatch(e -> e.aggregateId().equals(id) && e.eventType().endsWith(".requested"))) {
            if (Instant.now().isAfter(deadline)) throw new AssertionError("requested not published");
            Thread.sleep(100);
        }
        // O Aircraft aceita
        publishAsAircraft("aircraft.aircraft.maintenance-started", reg, 1, Map.of("registrationNumber", reg,
                "modelName", "A320", "status", "UNDER_MAINTENANCE", "maintenanceRecordId", id));
        eventually(get("/api/v1/maintenance-records/" + id).header("Authorization", TECH), b -> b.contains("\"ONGOING\""));
        Instant whileOngoing = Instant.now();
        Thread.sleep(50);

        mvc.perform(patch("/api/v1/maintenance-records/" + id + "/complete").header("Authorization", TECH).header("If-Match", "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"notes\":\"All good\",\"cost\":1200,\"actualDurationMinutes\":450}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.version").value(2));
        // concorrência otimista: a mesma versão outra vez → 409
        mvc.perform(patch("/api/v1/maintenance-records/" + id + "/complete").header("Authorization", TECH).header("If-Match", "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"notes\":\"again\",\"cost\":1,\"actualDurationMinutes\":1}"))
                .andExpect(status().isConflict());

        MvcResult history = eventually(get("/api/v1/maintenance-records/" + id + "/history").header("Authorization", TECH),
                b -> b.contains("\"completed\""));
        JsonNode events = json.readTree(history.getResponse().getContentAsString());
        assertThat(events).hasSize(3);
        assertThat(events.get(0).get("event").asString()).isEqualTo("requested");
        assertThat(events.get(1).get("event").asString()).isEqualTo("started");
        assertThat(events.get(2).get("event").asString()).isEqualTo("completed");

        mvc.perform(get("/api/v1/maintenance-records/" + id + "?at=" + whileOngoing).header("Authorization", TECH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ONGOING"));
    }

    @Test
    void rejectedByAircraftIsCompensatedWithTheReason() throws Exception {
        String reg = regOwnedBy1(partitioner).replace("Z", "Y");
        if (partitioner.ownerOf(reg) != 1) reg = regOwnedBy1(partitioner);
        aircraftExists(reg, "IN_FLIGHT", 0);
        String id = open(reg);
        String eventId = publishAsAircraft("aircraft.aircraft.maintenance-rejected", reg, 0, Map.of("registrationNumber", reg,
                "modelName", "A320", "status", "IN_FLIGHT", "maintenanceRecordId", id, "reason", "Aircraft is IN_FLIGHT"));

        eventually(get("/api/v1/maintenance-records/" + id).header("Authorization", TECH), b -> b.contains("\"CANCELLED\""));
        assertThat(record(id).get("cancellationReason").asString()).contains("IN_FLIGHT");
        long version = record(id).get("version").asLong();

        // O mesmo evento outra vez (entrega duplicada) não tem efeito
        EventEnvelope dup = new EventEnvelope(eventId, "aircraft.aircraft.maintenance-started", 1, reg, 1, Instant.now(),
                "aircraft-r1", "c", null, json.valueToTree(Map.of("registrationNumber", reg, "maintenanceRecordId", id)));
        rabbitTemplate.send(MessagingNames.EVENTS_EXCHANGE, "aircraft.aircraft.maintenance-started",
                MessageBuilder.withBody(json.writeValueAsBytes(dup)).setContentType(MessageProperties.CONTENT_TYPE_JSON).build());
        Thread.sleep(1000);
        assertThat(record(id).get("version").asLong()).isEqualTo(version);
        assertThat(record(id).get("status").asString()).isEqualTo("CANCELLED");
    }

    @Test
    void noAnswerFromAircraftTimesOutAndCompensates() throws Exception {
        observe();
        String reg = regOwnedBy1(partitioner).replace("Z", "X");
        if (partitioner.ownerOf(reg) != 1) reg = regOwnedBy1(partitioner);
        aircraftExists(reg, "AVAILABLE", 0);
        String id = open(reg);

        eventually(get("/api/v1/maintenance-records/" + id).header("Authorization", TECH), b -> b.contains("\"CANCELLED\""));
        assertThat(record(id).get("cancellationReason").asString()).contains("Saga timeout");
        Instant deadline = Instant.now().plusSeconds(10);
        while (drainObserved().stream().noneMatch(e -> e.aggregateId().equals(id) && e.eventType().endsWith(".cancelled"))) {
            if (Instant.now().isAfter(deadline)) throw new AssertionError("cancelled not published");
            Thread.sleep(100);
        }
    }

    @Test
    void openingIsValidatedAgainstTheLocalCopyOfAircraft() throws Exception {
        String unknown = "CS-QQQ";
        if (partitioner.ownerOf(unknown) != 1) unknown = "CS-QQR";
        mvc.perform(post("/api/v1/maintenance-records").header("Authorization", TECH).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"aircraftRegistration":"%s","templateId":"%s","description":"x","startDate":"2026-11-17",
                                 "expectedDurationMinutes":60,"componentCategory":"ENGINE"}""".formatted(unknown, A_CHECK)))
                .andExpect(status().isUnprocessableContent());
        mvc.perform(post("/api/v1/maintenance-records").header("Authorization", TECH).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"aircraftRegistration":"CS-TVA","templateId":"%s","description":"x","startDate":"2026-11-17",
                                 "expectedDurationMinutes":60,"componentCategory":"WINGS"}""".formatted(A_CHECK)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void seedsTemplatesReportsAndAlertsAreServedByTheReadModel() throws Exception {
        // CS-TVA e CS-TNA são da dona 1: os registos semeados aparecem na projeção
        eventually(get("/api/v1/maintenance-records/search?aircraft=CS-TVA").header("Authorization", TECH),
                b -> b.contains("CS-TVA"));
        eventually(get("/api/v1/maintenance-templates").header("Authorization", TECH), b -> b.contains("A-Check"));
        mvc.perform(get("/api/v1/maintenance-records/reports/costs?type=MODEL").header("Authorization", ATCC)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/maintenance-records/alerts").header("Authorization", ATCC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.computedAt").exists());
        mvc.perform(get("/api/v1/maintenance-records/ongoing").header("Authorization", SUPERVISOR)).andExpect(status().isOk());
    }
}
