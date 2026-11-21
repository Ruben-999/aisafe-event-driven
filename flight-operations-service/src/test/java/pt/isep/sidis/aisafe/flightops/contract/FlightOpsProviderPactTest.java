package pt.isep.sidis.aisafe.flightops.contract;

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
import pt.isep.sidis.aisafe.flightops.application.FlightView;
import pt.isep.sidis.aisafe.flightops.command.FlightEvents;
import pt.isep.sidis.aisafe.flightops.domain.FlightSchedule;
import pt.isep.sidis.aisafe.flightops.domain.RouteSnapshot;
import pt.isep.sidis.aisafe.flightops.domain.ScheduledFlight;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Map;
import java.util.UUID;

/**
 * Testes de contrato do lado <b>produtor</b> (Pact): verifica que os eventos {@code flightops.flight.*} que o Flight
 * Ops publica cumprem os pactos de quem os consome ({@code *-flight-operations-service.json} em
 * {@code contracts/pacts/}, por exemplo o do Routes para a popularidade US214). O payload é construído com o mesmo
 * código que a dona usa antes de o gravar na outbox ({@link FlightView#of}), a partir de um agregado real.
 */
@Provider("flight-operations-service")
@PactFolder("../contracts/pacts")
@IgnoreNoPactsToVerify
class FlightOpsProviderPactTest {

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

    @PactVerifyProvider("a flight scheduled event")
    MessageAndMetadata flightScheduled() {
        String routeId = UUID.nameUUIDFromBytes("route:LIS-OPO".getBytes(StandardCharsets.UTF_8)).toString();
        ScheduledFlight flight = ScheduledFlight.schedule("CS-TST", "A320", new RouteSnapshot(routeId, "LIS", "OPO", 55),
                new FlightSchedule(LocalDate.of(2026, 11, 25), LocalTime.of(8, 0)),
                Instant.parse("2026-11-17T10:00:00Z"), "flightops-cmd-r1");
        return new MessageAndMetadata(json.writeValueAsBytes(FlightView.of(flight)),
                Map.of("eventType", FlightEvents.SCHEDULED));
    }
}
