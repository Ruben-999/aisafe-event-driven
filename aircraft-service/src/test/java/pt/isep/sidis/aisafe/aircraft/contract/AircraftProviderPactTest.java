package pt.isep.sidis.aisafe.aircraft.contract;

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
import pt.isep.sidis.aisafe.aircraft.application.AircraftModelState;
import pt.isep.sidis.aisafe.aircraft.command.AircraftEvents;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftModel;
import pt.isep.sidis.aisafe.aircraft.domain.Manufacturer;
import pt.isep.sidis.aisafe.aircraft.domain.ModelSpecifications;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Map;

/**
 * Testes de contrato do lado <b>produtor</b> (Pact): verifica que os eventos {@code aircraft.model.*} que o Aircraft
 * publica cumprem os pactos de quem os consome ({@code *-aircraft-service.json} em {@code contracts/pacts/}, por
 * exemplo o do Airports para US106a). O payload é construído com o mesmo código que a dona usa antes de o gravar na
 * outbox ({@link AircraftModelState#of}), a partir de um agregado real.
 */
@Provider("aircraft-service")
@PactFolder("../contracts/pacts")
@IgnoreNoPactsToVerify
class AircraftProviderPactTest {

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

    @PactVerifyProvider("an aircraft model registered event")
    MessageAndMetadata modelRegistered() {
        AircraftModel a320 = AircraftModel.register("A320", Manufacturer.AIRBUS,
                new ModelSpecifications(150, 24000.0, 6100.0, 840.0), null, Instant.parse("2026-11-17T10:00:00Z"),
                "aircraft-r1");
        return new MessageAndMetadata(json.writeValueAsBytes(AircraftModelState.of(a320)),
                Map.of("eventType", AircraftEvents.MODEL_REGISTERED));
    }
}
