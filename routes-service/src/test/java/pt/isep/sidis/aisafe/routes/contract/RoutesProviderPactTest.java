package pt.isep.sidis.aisafe.routes.contract;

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
import pt.isep.sidis.aisafe.routes.application.HistoryView;
import pt.isep.sidis.aisafe.routes.application.RouteEventPayload;
import pt.isep.sidis.aisafe.routes.application.RouteView;
import pt.isep.sidis.aisafe.routes.command.RouteEvents;
import pt.isep.sidis.aisafe.routes.domain.FlightRoute;
import pt.isep.sidis.aisafe.routes.domain.IataCode;
import pt.isep.sidis.aisafe.routes.domain.RouteId;
import pt.isep.sidis.aisafe.routes.domain.RouteRequirements;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Map;

/**
 * Testes de contrato do lado <b>produtor</b> (Pact): verifica que os eventos {@code routes.route.*} que o Routes publica
 * cumprem os pactos de quem os consome (ficheiros {@code *-routes-service.json} em {@code contracts/pacts/}, por exemplo
 * o do Airports). O payload é construído com o mesmo código que a dona usa antes de o gravar na outbox
 * ({@link RouteEventPayload#of}), a partir de uma rota real.
 */
@Provider("routes-service")
@PactFolder("../contracts/pacts")
@IgnoreNoPactsToVerify
class RoutesProviderPactTest {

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

    @PactVerifyProvider("a route created event")
    MessageAndMetadata routeCreated() {
        IataCode lis = new IataCode("LIS");
        IataCode opo = new IataCode("OPO");
        FlightRoute route = FlightRoute.create(RouteId.forPair(lis, opo), lis, opo, 277.8,
                new RouteRequirements(500.0, 100), 55, Instant.parse("2026-11-17T10:00:00Z"), "routes-r1");
        RouteEventPayload payload = RouteEventPayload.of(RouteView.of(route),
                route.getHistory().stream().map(HistoryView::of).toList());
        return new MessageAndMetadata(json.writeValueAsBytes(payload), Map.of("eventType", RouteEvents.ROUTE_CREATED));
    }
}
