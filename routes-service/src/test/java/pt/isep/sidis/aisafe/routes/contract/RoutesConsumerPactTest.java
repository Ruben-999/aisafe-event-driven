package pt.isep.sidis.aisafe.routes.contract;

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
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.routes.command.reference.AirportRef;
import pt.isep.sidis.aisafe.routes.command.reference.AirportRefRepository;
import pt.isep.sidis.aisafe.routes.command.reference.AirportReplicaProjector;
import pt.isep.sidis.aisafe.routes.query.AirportCatalogProjector;
import pt.isep.sidis.aisafe.routes.query.FlightUsageProjector;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Testes de contrato do lado <b>consumidor</b> (Pact, <i>message pacts</i>): o Routes declara o que precisa dos eventos
 * do Airports (cópia local para validar a US110 e catálogo para US209/US216) e do Flight Ops (popularidade, US214).
 * Cada mensagem do pacto é entregue ao código real do projetor; o pacto fica em {@code contracts/pacts/}.
 */
@ExtendWith(PactConsumerTestExt.class)
class RoutesConsumerPactTest {

    static {
        System.setProperty("pact.rootDir", "../contracts/pacts");
    }

    private static final String CONSUMER = "routes-service";
    private final ObjectMapper json = JsonMapper.builder().build();

    private EventEnvelope envelope(Message message, long version) {
        JsonNode payload = json.readTree(message.contentsAsString());
        String type = String.valueOf(message.getMetadata().get("eventType"));
        return new EventEnvelope(UUID.randomUUID().toString(), type, 1, "agg", version, Instant.now(), "pact",
                UUID.randomUUID().toString(), null, payload);
    }

    private static PactDslJsonBody airport(String status) {
        return new PactDslJsonBody()
                .stringMatcher("iataCode", "[A-Z]{3}", "OPO")
                .decimalType("latitude", 41.2481)
                .decimalType("longitude", -8.6814)
                .stringMatcher("status", "OPERATIONAL|CLOSED|UNDER_MAINTENANCE", status);
    }

    // --------------------------------------------------------------------------------- airports.airport.*

    @Pact(consumer = CONSUMER, provider = "airports-service")
    MessagePact airportEvents(MessagePactBuilder builder) {
        return builder
                .expectsToReceive("an airport registered event")
                .withMetadata(Map.of("eventType", "airports.airport.registered"))
                .withContent(airport("OPERATIONAL"))
                .expectsToReceive("an airport closed event")
                .withMetadata(Map.of("eventType", "airports.airport.updated"))
                .withContent(airport("CLOSED"))
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "airportEvents", providerName = "airports-service", providerType = ProviderType.ASYNCH,
            pactVersion = PactSpecVersion.V3)
    void airportEventsFeedTheLocalCopyAndTheCatalog(List<Message> messages) {
        AirportRefRepository repo = mock(AirportRefRepository.class);
        when(repo.findById(anyString())).thenReturn(Optional.empty());
        AirportReplicaProjector copy = new AirportReplicaProjector(repo);
        copy.handle(envelope(messages.get(0), 0));

        ArgumentCaptor<AirportRef> saved = ArgumentCaptor.forClass(AirportRef.class);
        verify(repo).save(saved.capture());
        AirportRef ref = saved.getValue();
        assertThat(ref.getIataCode()).isEqualTo("OPO");
        assertThat(ref.getStatus()).isEqualTo("OPERATIONAL");
        assertThat(ref.getLatitude()).isEqualTo(41.2481);
        assertThat(ref.getLongitude()).isEqualTo(-8.6814);

        // o evento de fecho (versão maior) atualiza a cópia: deixa de se poder criar rotas para lá
        when(repo.findById("OPO")).thenReturn(Optional.of(ref));
        copy.handle(envelope(messages.get(1), 1));
        assertThat(ref.getStatus()).isEqualTo("CLOSED");
        assertThat(copy.findAirport("OPO")).get().extracting(a -> a.operational()).isEqualTo(false);

        MongoTemplate mongo = mock(MongoTemplate.class);
        new AirportCatalogProjector(mongo).handle(envelope(messages.get(0), 0));
        verify(mongo).save(new AirportCatalogProjector.AirportEntry("OPO", "OPERATIONAL", 0));
    }

    // --------------------------------------------------------------------------------- flightops.flight.*

    @Pact(consumer = CONSUMER, provider = "flight-operations-service")
    MessagePact flightEvents(MessagePactBuilder builder) {
        return builder
                .expectsToReceive("a flight scheduled event")
                .withMetadata(Map.of("eventType", "flightops.flight.scheduled"))
                .withContent(new PactDslJsonBody()
                        .uuid("id", "0d8f6a52-6a8a-4b44-9f0e-3b6f4a7c1e11")
                        .uuid("routeId", "61355009-2d63-3632-8013-2c8e5a3d68a2")
                        .stringType("status", "SCHEDULED"))
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "flightEvents", providerName = "flight-operations-service", providerType = ProviderType.ASYNCH,
            pactVersion = PactSpecVersion.V3)
    void aFlightEventCountsForTheRoutePopularity(List<Message> messages) {
        MongoTemplate mongo = mock(MongoTemplate.class);
        new FlightUsageProjector(mongo).handle(envelope(messages.get(0), 0));
        verify(mongo).save(new FlightUsageProjector.FlightEntry("0d8f6a52-6a8a-4b44-9f0e-3b6f4a7c1e11",
                "61355009-2d63-3632-8013-2c8e5a3d68a2", "SCHEDULED", 0));
    }
}
