package pt.isep.sidis.aisafe.airports.contract;

import au.com.dius.pact.consumer.MessagePactBuilder;
import au.com.dius.pact.consumer.dsl.PactDslJsonBody;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.consumer.junit5.ProviderType;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.annotations.Pact;
import au.com.dius.pact.core.model.messaging.Message;
import au.com.dius.pact.core.model.messaging.MessagePact;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import pt.isep.sidis.aisafe.airports.command.reference.AircraftModelRef;
import pt.isep.sidis.aisafe.airports.command.reference.AircraftModelRefRepository;
import pt.isep.sidis.aisafe.airports.command.reference.AircraftModelReplicaProjector;
import pt.isep.sidis.aisafe.airports.query.RouteCountProjector;
import pt.isep.sidis.aisafe.airports.query.RouteRefDocument;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Testes de contrato do lado <b>consumidor</b> (Pact, <i>message pacts</i>): o Airports declara o que precisa dos
 * eventos que consome para as suas cópias locais (Desenho §6.4) e o pacto fica em {@code contracts/pacts/}, onde o
 * produtor o verifica sem ser preciso arrancar o sistema.
 *
 * <p>Cada mensagem do pacto é entregue ao <b>código real</b> do consumidor (o projetor), por isso o contrato descreve
 * exatamente os campos que o código lê — nem mais (o produtor pode acrescentar campos: <i>tolerant reader</i>), nem
 * menos.</p>
 */
@ExtendWith(PactConsumerTestExt.class)
class AirportsConsumerPactTest {

    static {
        System.setProperty("pact.rootDir", "../contracts/pacts");
    }

    private static final String CONSUMER = "airports-service";
    private final ObjectMapper json = JsonMapper.builder().build();

    private EventEnvelope envelope(Message message) {
        JsonNode payload = json.readTree(message.contentsAsString());
        String type = String.valueOf(message.getMetadata().get("eventType"));
        return new EventEnvelope(UUID.randomUUID().toString(), type, 1, "agg", 0, Instant.now(), "pact",
                UUID.randomUUID().toString(), null, payload);
    }

    // ------------------------------------------------------------------ routes.route.* → US210 (nº de rotas)

    @Pact(consumer = CONSUMER, provider = "routes-service")
    MessagePact routeEvents(MessagePactBuilder builder) {
        return builder
                .expectsToReceive("a route created event")
                .withMetadata(Map.of("eventType", "routes.route.created"))
                .withContent(new PactDslJsonBody()
                        .uuid("id", "61355009-2d63-3632-8013-2c8e5a3d68a2")
                        .stringMatcher("originIata", "[A-Z]{3}", "LIS")
                        .stringMatcher("destinationIata", "[A-Z]{3}", "OPO")
                        .stringMatcher("status", "ACTIVE|INACTIVE", "ACTIVE"))
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "routeEvents", providerName = "routes-service", providerType = ProviderType.ASYNCH,
            pactVersion = PactSpecVersion.V3)
    void aRouteEventFeedsTheRouteCountProjection(List<Message> messages) {
        MongoTemplate mongo = mock(MongoTemplate.class);
        RouteCountProjector projector = new RouteCountProjector(mongo);
        projector.handle(envelope(messages.get(0)));

        ArgumentCaptor<RouteRefDocument> saved = ArgumentCaptor.forClass(RouteRefDocument.class);
        verify(mongo).save(saved.capture());
        assertThat(saved.getValue().originIata()).isEqualTo("LIS");
        assertThat(saved.getValue().destinationIata()).isEqualTo("OPO");
        assertThat(saved.getValue().status()).isEqualTo("ACTIVE");
    }

    // ------------------------------------------------------- aircraft.model.* → validar a certificação (US106a)

    @Pact(consumer = CONSUMER, provider = "aircraft-service")
    MessagePact aircraftModelEvents(MessagePactBuilder builder) {
        return builder
                .expectsToReceive("an aircraft model registered event")
                .withMetadata(Map.of("eventType", "aircraft.model.registered"))
                .withContent(new PactDslJsonBody()
                        .stringType("modelName", "A320")
                        .stringType("manufacturer", "Airbus"))
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "aircraftModelEvents", providerName = "aircraft-service", providerType = ProviderType.ASYNCH,
            pactVersion = PactSpecVersion.V3)
    void anAircraftModelEventFeedsTheLocalCopyUsedToCertify(List<Message> messages) {
        AircraftModelRefRepository repo = mock(AircraftModelRefRepository.class);
        when(repo.findById(anyString())).thenReturn(Optional.empty());
        AircraftModelReplicaProjector projector = new AircraftModelReplicaProjector(repo);
        projector.handle(envelope(messages.get(0)));

        ArgumentCaptor<AircraftModelRef> saved = ArgumentCaptor.forClass(AircraftModelRef.class);
        verify(repo).save(saved.capture());
        assertThat(saved.getValue().getModelName()).isEqualTo("A320");
        assertThat(saved.getValue().getManufacturer()).isEqualTo("Airbus");

        // e a certificação passa a ser aceite para esse modelo/fabricante
        when(repo.findById(eq("A320"))).thenReturn(Optional.of(saved.getValue()));
        projector.requireModel("A320", "airbus");
        verify(repo, org.mockito.Mockito.atLeastOnce()).findById(any());
    }
}
