package pt.isep.sidis.aisafe.flightops.application;

import org.springframework.stereotype.Service;
import pt.isep.sidis.aisafe.flightops.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Estatísticas de voos (sem os cancelados) sobre a projeção: voos e minutos por aeronave, voos por rota. No A1 eram
 * contratos chamados por outros componentes; no A2 cada serviço que precisa destes números tem a sua própria projeção
 * dos eventos {@code flightops.flight.*}, e estes endpoints ficam como consulta.
 */
@Service
@ConditionalOnQuerySide
public class FlightStatsService {

    private final FlightQueryService flights;
    private final String instanceId;

    public FlightStatsService(FlightQueryService flights, InstanceProperties instance) {
        this.flights = flights;
        this.instanceId = instance.id();
    }

    public Aggregated<List<FlightStats.ByAircraft>> byAircraft() {
        Map<String, List<FlightView>> byAircraft = active().collect(
                Collectors.groupingBy(FlightView::aircraftRegistration, TreeMap::new, Collectors.toList()));
        List<FlightStats.ByAircraft> result = byAircraft.entrySet().stream()
                .map(e -> new FlightStats.ByAircraft(e.getKey(), e.getValue().size(),
                        e.getValue().stream().mapToLong(FlightView::estimatedFlightTimeMinutes).sum()))
                .toList();
        return Aggregated.local(result, instanceId);
    }

    public Aggregated<List<FlightStats.ByRoute>> byRoute() {
        List<FlightStats.ByRoute> result = active().collect(Collectors.groupingBy(FlightView::routeId, Collectors.counting()))
                .entrySet().stream().map(e -> new FlightStats.ByRoute(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(FlightStats.ByRoute::flights).reversed().thenComparing(FlightStats.ByRoute::routeId))
                .toList();
        return Aggregated.local(result, instanceId);
    }

    private java.util.stream.Stream<FlightView> active() {
        return flights.all().stream().filter(f -> !f.canceled());
    }
}
