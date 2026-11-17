package pt.isep.sidis.aisafe.flightops.application;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import pt.isep.sidis.aisafe.flightops.domain.ScheduledFlight;
import pt.isep.sidis.aisafe.flightops.domain.ScheduledFlightRepository;
import pt.isep.sidis.aisafe.flightops.infrastructure.InstanceProperties;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Contratos de estatísticas para os outros componentes — substituem os JOINs do monólito com {@code ScheduledFlight}
 * (US204, US206, US214) e dão as horas de voo aos alertas do Maintenance (US222). Fase 0 do A2: só os voos desta
 * instância; na versão final cada serviço que precisa destes números mantém a sua própria projeção dos eventos
 * {@code flightops.flight.*} e estes endpoints deixam de ser chamados por outros serviços.
 * Voos cancelados não contam. As durações vêm do snapshot da rota guardado em cada voo.
 */
@Service
public class FlightStatsService {

    private final ScheduledFlightRepository repository;
    private final String replicaId;

    public FlightStatsService(ScheduledFlightRepository repository, InstanceProperties replica) {
        this.repository = repository;
        this.replicaId = replica.id();
    }

    public Aggregated<List<FlightStats.ByAircraft>> byAircraft() {
        Map<String, long[]> totals = new TreeMap<>();
        localByAircraft().forEach(s -> add(totals, s));
        List<FlightStats.ByAircraft> result = totals.entrySet().stream()
                .map(e -> new FlightStats.ByAircraft(e.getKey(), e.getValue()[0], e.getValue()[1])).toList();
        return Aggregated.local(result, replicaId);
    }

    public Aggregated<List<FlightStats.ByRoute>> byRoute() {
        Map<String, Long> totals = new TreeMap<>();
        localByRoute().forEach(s -> totals.merge(s.routeId(), s.flights(), Long::sum));
        List<FlightStats.ByRoute> result = totals.entrySet().stream()
                .map(e -> new FlightStats.ByRoute(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(FlightStats.ByRoute::flights).reversed().thenComparing(FlightStats.ByRoute::routeId))
                .toList();
        return Aggregated.local(result, replicaId);
    }

    @Transactional(readOnly = true)
    public List<FlightStats.ByAircraft> localByAircraft() {
        return active().collect(Collectors.groupingBy(ScheduledFlight::getAircraftRegistration, TreeMap::new, Collectors.toList()))
                .entrySet().stream()
                .map(e -> new FlightStats.ByAircraft(e.getKey(), e.getValue().size(),
                        e.getValue().stream().mapToLong(f -> f.getRoute().estimatedFlightTimeMinutes()).sum()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<FlightStats.ByRoute> localByRoute() {
        return active().collect(Collectors.groupingBy(f -> f.getRoute().routeId(), TreeMap::new, Collectors.counting()))
                .entrySet().stream().map(e -> new FlightStats.ByRoute(e.getKey(), e.getValue())).toList();
    }

    private java.util.stream.Stream<ScheduledFlight> active() {
        return repository.findAll().stream().filter(f -> f.getStatus().occupiesAircraft());
    }

    private static void add(Map<String, long[]> totals, FlightStats.ByAircraft s) {
        long[] t = totals.computeIfAbsent(s.aircraftRegistration().toUpperCase(), k -> new long[2]);
        t[0] += s.flights();
        t[1] += s.totalMinutes();
    }
}
