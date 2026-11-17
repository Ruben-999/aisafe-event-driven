package pt.isep.sidis.aisafe.maintenance.application;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import pt.isep.sidis.aisafe.maintenance.query.AlertCache;
import pt.isep.sidis.aisafe.messaging.ConditionalOnQuerySide;
import java.time.Instant;
import pt.isep.sidis.aisafe.maintenance.application.RemoteData.AircraftInfo;
import pt.isep.sidis.aisafe.maintenance.domain.RecordSearchCriteria;
import pt.isep.sidis.aisafe.maintenance.domain.RecordStatus;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Relatórios sobre os registos de todos os shards (US117, US220, US221) e alertas de manutenção (US222).
 * No monólito, US220 por modelo e US221 eram JOINs com a tabela de aeronaves; aqui usam o modelo guardado no registo
 * (snapshot), por isso não precisam do Aircraft. Os alertas precisam da frota (Aircraft) e, se disponível, das horas de
 * voo (Flight Ops).
 */
@Service
@ConditionalOnQuerySide
public class ReportService {

    private final RecordQueryService records;
    private final ObjectProvider<AlertCache> cache;
    private final Clock clock;

    public ReportService(RecordQueryService records, ObjectProvider<AlertCache> cache, Clock clock) {
        this.records = records;
        this.cache = cache;
        this.clock = clock;
    }

    public record MaintenanceHours(double totalHours, int records) {}

    public record CostItem(String identifier, double totalCost, int records) {}

    public record CostReport(String reportType, List<CostItem> items) {}

    public record TurnaroundItem(String modelName, double avgTurnaroundMinutes, int records) {}

    public record Alert(String aircraftRegistration, String modelName, String templateId, String templateName,
                        String reason, LocalDate lastCompletedOn, Long daysSinceLast, Double flightHoursSinceLast) {}

    /**
     * @param flightHoursCheck OK quando há horas de voo projetadas (eventos do Flight Ops), NO_DATA quando ainda não
     * @param computedAt       quando foi calculado (os alertas dependem da hora: cache curta no Redis)
     */
    public record AlertReport(List<Alert> alerts, String flightHoursCheck, int aircraftChecked, Instant computedAt) {}

    /** US117 — horas de manutenção (duração prevista) de todos os registos não cancelados. */
    public Aggregated<MaintenanceHours> maintenanceHours() {
        var all = records.search(RecordSearchCriteria.all());
        var valid = all.value().stream().filter(r -> !r.cancelled()).toList();
        double minutes = valid.stream().mapToInt(RecordView::expectedDurationMinutes).sum();
        return new Aggregated<>(new MaintenanceHours(round(minutes / 60.0), valid.size()), List.of(), all.servedBy());
    }

    /** US220 — custos das manutenções concluídas, por aeronave ({@code AIRCRAFT}) ou por modelo ({@code MODEL}). */
    public Aggregated<CostReport> costs(String type) {
        String normalized = type == null ? "" : type.trim().toUpperCase();
        Function<RecordView, String> key = switch (normalized) {
            case "AIRCRAFT" -> RecordView::aircraftRegistration;
            case "MODEL" -> RecordView::modelName;
            default -> throw new IllegalArgumentException("Invalid report type '" + type + "' (must be AIRCRAFT or MODEL).");
        };
        var completed = records.search(RecordSearchCriteria.withStatus(RecordStatus.COMPLETED));
        List<CostItem> items = completed.value().stream()
                .collect(Collectors.groupingBy(key, TreeMap::new, Collectors.toList()))
                .entrySet().stream()
                .map(e -> new CostItem(e.getKey(), round(e.getValue().stream().mapToDouble(r -> r.cost() == null ? 0 : r.cost()).sum()),
                        e.getValue().size()))
                .sorted(Comparator.comparingDouble(CostItem::totalCost).reversed().thenComparing(CostItem::identifier))
                .toList();
        return new Aggregated<>(new CostReport(normalized, items), List.of(), completed.servedBy());
    }

    /** US221 — tempo médio de resolução (duração real) por modelo de aeronave. */
    public Aggregated<List<TurnaroundItem>> turnaround() {
        var completed = records.search(RecordSearchCriteria.withStatus(RecordStatus.COMPLETED));
        List<TurnaroundItem> items = completed.value().stream()
                .collect(Collectors.groupingBy(RecordView::modelName, TreeMap::new, Collectors.toList()))
                .entrySet().stream()
                .map(e -> new TurnaroundItem(e.getKey(),
                        round(e.getValue().stream().mapToInt(RecordView::actualDurationMinutes).average().orElse(0)),
                        e.getValue().size()))
                .toList();
        return new Aggregated<>(items, List.of(), completed.servedBy());
    }

    /**
     * US222 — aeronaves com manutenção vencida, calculado no momento do pedido (não há scheduler nem tabela de
     * alertas: nenhuma réplica gera alertas duplicados e não é preciso eleger um líder). Para cada aeronave da frota e
     * cada template aplicável ao seu modelo, olha para a última manutenção concluída com esse template (em todos os
     * shards): vencida se nunca foi feita, se passaram os dias do intervalo, ou se voou as horas do intervalo desde então.
     */
    public Aggregated<AlertReport> alerts() {
        AlertCache c = cache.getIfAvailable();
        AlertReport report = c == null ? computeAlerts() : c.getOrCompute(this::computeAlerts).report();
        return Aggregated.local(report, null);
    }

    /**
     * US222 — aeronaves com manutenção vencida. Depende da hora atual, por isso é calculado na leitura (a partir das
     * projeções: frota, templates, registos concluídos, horas de voo) e guardado pouco tempo no Redis. Para cada
     * aeronave e cada template aplicável ao seu modelo: vencida se nunca foi feita, se passaram os dias do intervalo
     * ou se voou as horas do intervalo desde a última.
     */
    public AlertReport computeAlerts() {
        List<AircraftInfo> fleet = records.fleet().stream().filter(a -> !"INACTIVE".equalsIgnoreCase(a.status())).toList();
        Map<String, Double> flightHours = records.flightHoursByAircraft();
        String flightHoursCheck = flightHours.isEmpty() ? "NO_DATA" : "OK";
        var completed = records.search(RecordSearchCriteria.withStatus(RecordStatus.COMPLETED));
        Map<String, RecordView> lastByAircraftAndTemplate = new HashMap<>();
        for (RecordView r : completed.value()) {
            lastByAircraftAndTemplate.merge(r.aircraftRegistration() + "|" + r.templateId(), r,
                    (a, b) -> a.completionDate().isAfter(b.completionDate()) ? a : b);
        }
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        List<TemplateState> templates = records.templates();
        List<Alert> alerts = new ArrayList<>();
        for (AircraftInfo aircraft : fleet) {
            for (TemplateState template : templates) {
                if (!appliesTo(template, aircraft.modelName())) continue;
                RecordView last = lastByAircraftAndTemplate.get(aircraft.registrationNumber().toUpperCase() + "|" + template.id());
                Alert alert = evaluate(aircraft, template, last, today, flightHours);
                if (alert != null) alerts.add(alert);
            }
        }
        alerts.sort(Comparator.comparing(Alert::aircraftRegistration).thenComparing(Alert::templateName));
        return new AlertReport(alerts, flightHoursCheck, fleet.size(), clock.instant());
    }

    private static boolean appliesTo(TemplateState t, String modelName) {
        return modelName != null && t.applicableModels().stream().anyMatch(m -> m.equalsIgnoreCase(modelName));
    }

    private static Alert evaluate(AircraftInfo aircraft, TemplateState template, RecordView last, LocalDate today,
                                  Map<String, Double> flightHours) {
        String reg = aircraft.registrationNumber().toUpperCase();
        if (last == null) {
            return new Alert(reg, aircraft.modelName(), template.id(), template.name(), "NEVER_PERFORMED", null, null, null);
        }
        long days = ChronoUnit.DAYS.between(last.completionDate(), today);
        Integer intervalDays = template.calendarDays();
        Integer intervalHours = template.flightHours();
        Double hoursSince = null;
        if (!flightHours.isEmpty()) {
            double now = flightHours.getOrDefault(reg, 0.0);
            double atLast = last.aircraftFlightHoursAtCompletion() == null ? 0.0 : last.aircraftFlightHoursAtCompletion();
            hoursSince = round(Math.max(0, now - atLast));
        }
        if (intervalDays != null && days >= intervalDays) {
            return new Alert(reg, aircraft.modelName(), template.id(), template.name(),
                    "CALENDAR_DAYS (" + days + " ≥ " + intervalDays + ")", last.completionDate(), days, hoursSince);
        }
        if (intervalHours != null && hoursSince != null && hoursSince >= intervalHours) {
            return new Alert(reg, aircraft.modelName(), template.id(), template.name(),
                    "FLIGHT_HOURS (" + hoursSince + " ≥ " + intervalHours + ")", last.completionDate(), days, hoursSince);
        }
        return null;
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
