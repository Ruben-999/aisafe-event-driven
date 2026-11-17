package pt.isep.sidis.aisafe.aircraft.query;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Service;
import pt.isep.sidis.aisafe.aircraft.query.ActivityDocuments.FlightActivity;
import pt.isep.sidis.aisafe.aircraft.query.ActivityDocuments.MaintenanceActivity;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * {@code /api/v2/unicorns} — o "humor" de cada avião (pedido obrigatório do enunciado).
 *
 * <p><b>Encaixe no CQRS:</b> é uma vista que só existe no <b>lado de leitura</b> — não há modelo de escrita nem
 * comandos de "humor". Junta três contextos através de eventos (estado da aeronave: {@code aircraft.*}; manutenções:
 * {@code maintenance.record.*}; voos: {@code flightops.flight.*}), já projetados localmente em MongoDB. Como depende
 * da <b>hora atual</b> (voos nas próximas 24 h, dias desde a última manutenção) não pode ser uma projeção estática:
 * calcula-se na leitura e guarda-se 30 s no Redis ({@link UnicornCache}), com invalidação por eventos.</p>
 *
 * <p>Regras (a primeira que se aplica): INACTIVE → SLEEPY; UNDER_MAINTENANCE ou manutenção vencida (nenhuma concluída
 * há mais de {@value #MAINTENANCE_DAYS} dias) → GRUMPY; IN_FLIGHT → EXCITED; {@value #BUSY_FLIGHTS} ou mais voos nas
 * próximas 24 h → TIRED; senão HAPPY.</p>
 */
@Service
@ConditionalOnQuerySide
public class UnicornService {

    static final int MAINTENANCE_DAYS = 30;
    static final int BUSY_FLIGHTS = 3;

    public record Unicorn(String registrationNumber, String modelName, String aircraftStatus, String mood, String emoji,
                          List<String> reasons, int flightsNext24h, LocalDate lastMaintenance) {}

    public record UnicornReport(Instant computedAt, List<Unicorn> unicorns) {}

    private final MongoTemplate mongo;
    private final Clock clock;

    public UnicornService(MongoTemplate mongo, Clock clock) {
        this.mongo = mongo;
        this.clock = clock;
    }

    public UnicornReport compute() {
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
        LocalDate today = now.toLocalDate();
        Map<String, List<FlightActivity>> flights = mongo.findAll(FlightActivity.class).stream()
                .filter(f -> !f.canceled()).collect(Collectors.groupingBy(FlightActivity::registration));
        Map<String, List<MaintenanceActivity>> maintenance = mongo.findAll(MaintenanceActivity.class).stream()
                .collect(Collectors.groupingBy(MaintenanceActivity::registration));

        List<Unicorn> unicorns = new ArrayList<>();
        for (AircraftDocument a : mongo.findAll(AircraftDocument.class)) {
            String reg = a.registrationNumber();
            int next24h = (int) flights.getOrDefault(reg, List.of()).stream()
                    .filter(f -> !f.departure().isBefore(now) && f.departure().isBefore(now.plusHours(24))).count();
            LocalDate last = maintenance.getOrDefault(reg, List.of()).stream()
                    .filter(m -> "COMPLETED".equals(m.status())).map(MaintenanceActivity::completionDate)
                    .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
            boolean overdue = last == null || ChronoUnit.DAYS.between(last, today) > MAINTENANCE_DAYS;

            List<String> reasons = new ArrayList<>();
            if ("INACTIVE".equals(a.status())) reasons.add("Out of service (INACTIVE)");
            if ("UNDER_MAINTENANCE".equals(a.status())) reasons.add("Currently under maintenance");
            if (overdue) reasons.add(last == null ? "No completed maintenance on record"
                    : "Last maintenance " + ChronoUnit.DAYS.between(last, today) + " days ago (> " + MAINTENANCE_DAYS + ")");
            if ("IN_FLIGHT".equals(a.status())) reasons.add("Flying right now");
            if (next24h >= BUSY_FLIGHTS) reasons.add(next24h + " flights in the next 24 h");

            String mood;
            if ("INACTIVE".equals(a.status())) mood = "SLEEPY";
            else if ("UNDER_MAINTENANCE".equals(a.status()) || overdue) mood = "GRUMPY";
            else if ("IN_FLIGHT".equals(a.status())) mood = "EXCITED";
            else if (next24h >= BUSY_FLIGHTS) mood = "TIRED";
            else mood = "HAPPY";
            if (reasons.isEmpty()) reasons.add("Maintained, available and not overworked");

            unicorns.add(new Unicorn(reg, a.modelName(), a.status(), mood, emoji(mood), reasons, next24h, last));
        }
        unicorns.sort(Comparator.comparing(Unicorn::registrationNumber));
        return new UnicornReport(clock.instant(), unicorns);
    }

    private static String emoji(String mood) {
        return switch (mood) {
            case "SLEEPY" -> "😴";
            case "GRUMPY" -> "😾";
            case "EXCITED" -> "🤩";
            case "TIRED" -> "🥱";
            default -> "🦄";
        };
    }
}
