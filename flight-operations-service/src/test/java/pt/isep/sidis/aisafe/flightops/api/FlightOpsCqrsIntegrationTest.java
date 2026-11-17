package pt.isep.sidis.aisafe.flightops.api;

import org.junit.jupiter.api.BeforeEach;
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
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static pt.isep.sidis.aisafe.flightops.TestTokens.bearer;

/**
 * Flight Ops em CQRS contra RabbitMQ, PostgreSQL, MongoDB e Redis reais (instância 1 de 2, papel {@code all}). O teste
 * publica os eventos que o Aircraft, o Routes e o Airports publicariam (contrato de {@code docs/Eventos.md}); o Flight
 * Ops valida US212 só com as suas cópias locais — sem chamar ninguém.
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
class FlightOpsCqrsIntegrationTest {

    @Container @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:4.1-management");
    @Container @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    @Container @ServiceConnection
    static MongoDBContainer mongo = new MongoDBContainer("mongo:8.0");
    @Container @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    private static final String ATCC = bearer("atcc", "ATCC");
    private static final String ROUTE = UUID.randomUUID().toString();
    private static final String FAO_ROUTE = UUID.randomUUID().toString();
    private static final LocalDate DAY = LocalDate.now().plusDays(3);
    private static boolean referencesPublished;

    @Autowired MockMvc mvc;
    @Autowired RabbitTemplate rabbitTemplate;
    @Autowired ObjectMapper json;
    @Autowired Partitioner partitioner;

    private void publish(String type, String aggregateId, Map<String, Object> payload) {
        EventEnvelope e = new EventEnvelope(UUID.randomUUID().toString(), type, 1, aggregateId, 1, Instant.now(), "test",
                UUID.randomUUID().toString(), null, json.valueToTree(payload));
        rabbitTemplate.send(MessagingNames.EVENTS_EXCHANGE, type, MessageBuilder.withBody(json.writeValueAsBytes(e))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON).build());
    }

    @BeforeEach
    void references() throws Exception {
        if (referencesPublished) return;
        publish("aircraft.model.registered", "A320", Map.of("modelName", "A320", "manufacturer", "Airbus", "maximumRange", 6100.0, "revision", 1));
        for (String reg : List.of("CS-TST", "CS-NEW")) {
            publish("aircraft.aircraft.registered", reg, Map.of("registrationNumber", reg, "modelName", "A320",
                    "seatingCapacity", 150, "status", "AVAILABLE"));
        }
        publish("routes.route.created", ROUTE, Map.of("id", ROUTE, "originIata", "LIS", "destinationIata", "OPO",
                "estimatedFlightTimeMinutes", 55, "minimumRangeKm", 1000.0, "minimumCapacity", 120, "status", "ACTIVE"));
        publish("routes.route.created", FAO_ROUTE, Map.of("id", FAO_ROUTE, "originIata", "LIS", "destinationIata", "FAO",
                "estimatedFlightTimeMinutes", 45, "minimumRangeKm", 500.0, "minimumCapacity", 100, "status", "ACTIVE"));
        publish("airports.airport.registered", "LIS", Map.of("iataCode", "LIS", "status", "OPERATIONAL",
                "certifiedModels", List.of(Map.of("manufacturer", "Airbus", "modelName", "A320"))));
        publish("airports.airport.registered", "OPO", Map.of("iataCode", "OPO", "status", "OPERATIONAL",
                "certifiedModels", List.of(Map.of("manufacturer", "Airbus", "modelName", "A320"))));
        publish("airports.airport.registered", "FAO", Map.of("iataCode", "FAO", "status", "OPERATIONAL",
                "certifiedModels", List.of(Map.of("manufacturer", "Boeing", "modelName", "737-800"))));
        referencesPublished = true;
        Thread.sleep(1500); // as cópias locais chegam por eventos (consistência eventual)
    }

    private MockHttpServletRequestBuilder create(String reg, String route, String time) {
        return post("/api/v1/scheduled-flights").header("Authorization", ATCC).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"aircraftRegistration":"%s","routeId":"%s","date":"%s","time":"%s"}""".formatted(reg, route, DAY, time));
    }

    private MvcResult eventually(MockHttpServletRequestBuilder request) throws Exception {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        while (true) {
            MvcResult r = mvc.perform(request).andReturn();
            if (r.getResponse().getStatus() == 200) return r;
            if (Instant.now().isAfter(deadline)) throw new AssertionError("never 200: " + r.getResponse().getContentAsString());
            Thread.sleep(100);
        }
    }

    @Test
    void keysHaveTheExpectedOwners() {
        assertThat(partitioner.ownerOf("CS-TST")).isEqualTo(1);
        assertThat(partitioner.ownerOf("CS-NEW")).isEqualTo(2);
    }

    @Test
    void scheduleOnTheOwnerReadFromTheProjectionAndChangeStatus() throws Exception {
        MvcResult created = mvc.perform(create("cs-tst", ROUTE, "08:00"))
                .andExpect(status().isCreated())
                .andExpect(header().string("X-Command-Owner", "flightops-cmd-r1"))
                .andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.originIata").value("LIS"))
                .andReturn();
        String id = json.readTree(created.getResponse().getContentAsString()).get("id").asString();
        eventually(get("/api/v1/scheduled-flights/" + id).header("Authorization", ATCC));

        // sobreposição: a mesma aeronave à mesma hora (verificação local, todos os voos dela estão nesta dona)
        mvc.perform(create("CS-TST", ROUTE, "08:30")).andExpect(status().isConflict());

        mvc.perform(patch("/api/v1/scheduled-flights/" + id + "/status").header("Authorization", ATCC)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DELAYED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DELAYED"));
        mvc.perform(patch("/api/v1/scheduled-flights/" + id + "/status").header("Authorization", ATCC)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"IN_FLIGHT\"}"))
                .andExpect(status().isOk());
        mvc.perform(patch("/api/v1/scheduled-flights/" + id + "/status").header("Authorization", ATCC)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"SCHEDULED\"}"))
                .andExpect(status().isConflict());

        MvcResult stats = eventually(get("/api/v1/scheduled-flights/stats/by-aircraft").header("Authorization", ATCC));
        assertThat(stats.getResponse().getContentAsString()).contains("CS-TST");
    }

    @Test
    void validationUsesTheLocalCopiesOfOtherServices() throws Exception {
        mvc.perform(create("CS-TST", UUID.randomUUID().toString(), "15:00")).andExpect(status().isNotFound());   // rota desconhecida
        mvc.perform(create("CS-TST", FAO_ROUTE, "17:00")).andExpect(status().isUnprocessableContent());           // FAO não certifica o A320
        mvc.perform(create("CS-ABD", ROUTE, "19:00")).andExpect(status().isNotFound());                          // aeronave desconhecida
    }

    @Test
    void aFlightForTheOtherOwnerWaitsInItsQueueWith202() throws Exception {
        mvc.perform(create("CS-NEW", ROUTE, "12:00"))
                .andExpect(status().isAccepted())
                .andExpect(header().string("X-Command-Owner", "flightops-cmd-r2"));
    }
}
