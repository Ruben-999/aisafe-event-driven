package pt.isep.sidis.aisafe.routes.command.reference;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.messaging.ConditionalOnCommandSide;
import pt.isep.sidis.aisafe.messaging.EventEnvelope;
import pt.isep.sidis.aisafe.messaging.events.EventHandler;
import pt.isep.sidis.aisafe.routes.application.AirportDirectory;
import pt.isep.sidis.aisafe.routes.application.AirportInfo;
import pt.isep.sidis.aisafe.routes.command.RouteEvents;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Optional;

/**
 * Lado de escrita: mantém a cópia local dos aeroportos a partir de {@code airports.airport.*} e responde ao port
 * {@link AirportDirectory} usado na criação de rotas (US110). No A1 era um GET síncrono ao Airports, e com o Airports
 * em baixo não se criavam rotas (503); agora a validação é local.
 *
 * <p><b>Consistência eventual:</b> um aeroporto acabado de registar ou fechar pode ainda não ter chegado aqui (ms).
 * Idempotente: o payload é o estado completo e só se aplica se a versão for maior do que a guardada.</p>
 */
@Component
@ConditionalOnCommandSide
public class AirportReplicaProjector implements EventHandler, AirportDirectory {

    private final AirportRefRepository airports;

    public AirportReplicaProjector(AirportRefRepository airports) {
        this.airports = airports;
    }

    @Override
    public List<String> routingPatterns() {
        return List.of(RouteEvents.AIRPORT_EVENTS);
    }

    @Override
    @Transactional
    public void handle(EventEnvelope event) {
        JsonNode p = event.payload();
        String iata = p.path("iataCode").asString(event.aggregateId()).trim().toUpperCase();
        String status = p.path("status").asString("");
        Double lat = p.hasNonNull("latitude") ? p.get("latitude").asDouble() : null;
        Double lon = p.hasNonNull("longitude") ? p.get("longitude").asDouble() : null;
        long version = event.aggregateVersion();
        airports.findById(iata).ifPresentOrElse(
                a -> a.update(status, lat, lon, version),
                () -> airports.save(new AirportRef(iata, status, lat, lon, version)));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AirportInfo> findAirport(String iataCode) {
        return airports.findById(iataCode.trim().toUpperCase())
                .map(a -> new AirportInfo(a.getIataCode(), a.getLatitude(), a.getLongitude(), a.getStatus()));
    }
}
