package pt.isep.sidis.aisafe.aircraft.application;

import org.springframework.stereotype.Service;
import pt.isep.sidis.aisafe.aircraft.domain.AircraftSearchCriteria;
import pt.isep.sidis.aisafe.aircraft.infrastructure.remote.OtherComponentsClient;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Relatórios que cruzam o Aircraft com outros componentes. No monólito eram JOINs JPQL com a tabela de voos
 * (ScheduledFlight); com uma BD por componente passam a <b>composição via API</b>: o Aircraft pede dados já
 * agregados ao componente dono (Routes, Flight Ops) e junta-os com os seus.
 */
@Service
public class FleetReportService {

    public static final int TOP_N = 5;

    private final AircraftQueryService aircraft;
    private final OtherComponentsClient others;

    public FleetReportService(AircraftQueryService aircraft, OtherComponentsClient others) {
        this.aircraft = aircraft;
        this.others = others;
    }

    public record OperationalHours(String registrationNumber, String modelName, long flights, long totalMinutes) {
        public double totalHours() {
            return Math.round(totalMinutes / 60.0 * 100) / 100.0;
        }
    }

    public record ModelUtilization(String modelName, long value, String metric) {}

    public enum Metric {
        ASSIGNMENTS, FLIGHT_HOURS;

        public static Metric parse(String value) {
            if (value == null || value.isBlank()) return ASSIGNMENTS;
            return switch (value.trim().toLowerCase().replace('-', '_')) {
                case "assignments", "flights" -> ASSIGNMENTS;
                case "flight_hours", "hours" -> FLIGHT_HOURS;
                default -> throw new IllegalArgumentException(
                        "Invalid metric '" + value + "'. Must be 'assignments' or 'flight_hours'.");
            };
        }
    }

    /** US203 — rotas compatíveis com o alcance do modelo e os lugares desta aeronave (pede ao Routes). */
    public Aggregated<List<RouteSummary>> compatibleRoutes(String registration) {
        Aggregated<AircraftView> found = aircraft.find(registration);
        AircraftView a = found.value();
        if (a.maximumRange() == null) {
            throw new IllegalStateException("Aircraft model has no maximum range defined.");
        }
        List<RouteSummary> routes = others.compatibleRoutes(a.maximumRange(), a.seatingCapacity());
        return new Aggregated<>(routes, found.unavailableReplicas(), found.servedBy());
    }

    /** US206 — horas operacionais de cada aeronave da frota (aeronaves de todos os shards + voos do Flight Ops). */
    public Aggregated<List<OperationalHours>> operationalHours() {
        Aggregated<List<AircraftView>> fleet = aircraft.search(AircraftSearchCriteria.all());
        Map<String, FlightStats> stats = statsByRegistration();
        List<OperationalHours> result = fleet.value().stream()
                .map(a -> {
                    FlightStats s = stats.get(a.registrationNumber());
                    return new OperationalHours(a.registrationNumber(), a.modelName(),
                            s == null ? 0 : s.flights(), s == null ? 0 : s.totalMinutes());
                })
                .sorted(Comparator.comparingLong(OperationalHours::totalMinutes).reversed()
                        .thenComparing(OperationalHours::registrationNumber))
                .toList();
        return new Aggregated<>(result, fleet.unavailableReplicas(), fleet.servedBy());
    }

    /** US204 — top 5 modelos por nº de voos (assignments) ou minutos de voo (flight_hours). */
    public Aggregated<List<ModelUtilization>> topUtilizedModels(String metricName) {
        Metric metric = Metric.parse(metricName);
        Aggregated<List<AircraftView>> fleet = aircraft.search(AircraftSearchCriteria.all());
        Map<String, String> modelByRegistration = fleet.value().stream()
                .collect(Collectors.toMap(AircraftView::registrationNumber, AircraftView::modelName, (x, y) -> x));
        Map<String, Long> totals = new HashMap<>();
        for (FlightStats s : others.flightStatsByAircraft()) {
            String model = modelByRegistration.get(s.aircraftRegistration());
            if (model == null) continue; // aeronave num shard indisponível (resposta parcial)
            totals.merge(model, metric == Metric.ASSIGNMENTS ? s.flights() : s.totalMinutes(), Long::sum);
        }
        List<ModelUtilization> top = totals.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(TOP_N)
                .map(e -> new ModelUtilization(e.getKey(), e.getValue(), metric.name().toLowerCase()))
                .toList();
        return new Aggregated<>(top, fleet.unavailableReplicas(), fleet.servedBy());
    }

    private Map<String, FlightStats> statsByRegistration() {
        return others.flightStatsByAircraft().stream()
                .filter(s -> s.aircraftRegistration() != null)
                .collect(Collectors.toMap(s -> s.aircraftRegistration().toUpperCase(), Function.identity(),
                        (a, b) -> new FlightStats(a.aircraftRegistration(), a.flights() + b.flights(),
                                a.totalMinutes() + b.totalMinutes())));
    }
}
