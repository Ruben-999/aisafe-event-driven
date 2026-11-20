package pt.isep.sidis.aisafe.airports.contract;

import au.com.dius.pact.provider.MessageAndMetadata;
import au.com.dius.pact.provider.PactVerifyProvider;
import au.com.dius.pact.provider.junit5.MessageTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.IgnoreNoPactsToVerify;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.loader.PactFolder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import pt.isep.sidis.aisafe.airports.application.AirportEventPayload;
import pt.isep.sidis.aisafe.airports.application.AirportView;
import pt.isep.sidis.aisafe.airports.command.AirportEvents;
import pt.isep.sidis.aisafe.airports.domain.Airport;
import pt.isep.sidis.aisafe.airports.domain.AirportDetails;
import pt.isep.sidis.aisafe.airports.domain.AirportState;
import pt.isep.sidis.aisafe.airports.domain.Facility;
import pt.isep.sidis.aisafe.airports.domain.IataCode;
import pt.isep.sidis.aisafe.airports.domain.ModelCertification;
import pt.isep.sidis.aisafe.airports.domain.Runway;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Testes de contrato do lado <b>produtor</b> (Pact): verifica que os eventos {@code airports.airport.*} que o Airports
 * publica cumprem os pactos de quem os consome (ficheiros {@code *-airports-service.json} em {@code contracts/pacts/},
 * gerados pelos testes consumidores — por exemplo o do Routes). O payload é construído com o mesmo código que a dona
 * usa antes de o gravar na outbox ({@link AirportEventPayload#of}), a partir de um agregado real.
 */
@Provider("airports-service")
@PactFolder("../contracts/pacts")
@IgnoreNoPactsToVerify
class AirportsProviderPactTest {

    private final ObjectMapper json = JsonMapper.builder().build();

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verifyEventContract(PactVerificationContext context) {
        if (context != null) context.verifyInteraction();
    }

    @BeforeEach
    void target(PactVerificationContext context) {
        if (context != null) context.setTarget(new MessageTestTarget());
    }

    private static Airport opo() {
        Airport a = Airport.register(new IataCode("OPO"),
                new AirportDetails("Francisco Sá Carneiro Airport", "Porto", "Portugal", "Europe", "Europe/Lisbon", 41.2481, -8.6814),
                List.of(new Runway("17/35", 3480.0, "17")), List.of(new Facility("TERMINAL", "T1", "Main terminal")),
                List.of(), Instant.parse("2026-11-17T10:00:00Z"), "airports-r1");
        a.certify(new ModelCertification("Airbus", "A320"), Instant.parse("2026-11-17T10:00:00Z"));
        return a;
    }

    private MessageAndMetadata message(String eventType, AirportEventPayload payload) {
        return new MessageAndMetadata(json.writeValueAsBytes(payload), Map.of("eventType", eventType));
    }

    @PactVerifyProvider("an airport registered event")
    MessageAndMetadata airportRegistered() {
        return message(AirportEvents.AIRPORT_REGISTERED, AirportEventPayload.of(AirportView.of(opo()), "REGISTER"));
    }

    @PactVerifyProvider("an airport closed event")
    MessageAndMetadata airportClosed() {
        Airport a = opo();
        a.changeStatus(AirportState.CLOSED, Instant.parse("2026-11-18T10:00:00Z"));
        return message(AirportEvents.AIRPORT_UPDATED, AirportEventPayload.of(AirportView.of(a), "CHANGE_STATUS"));
    }
}
