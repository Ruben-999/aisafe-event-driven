package pt.isep.sidis.aisafe.aircraft.query;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Projeções do Aircraft com dados de <b>outros contextos</b> (lado de leitura): no A1 eram pedidos síncronos ao Flight
 * Ops e ao Routes; no A2 o Aircraft guarda o que precisa a partir dos eventos deles.
 */
public final class ActivityDocuments {

    private ActivityDocuments() {}

    /** Um voo ({@code flightops.flight.*}): horas de operação (US206), top de modelos (US204), unicorns. */
    @Document("flight_activity")
    public record FlightActivity(@Id String id, @Indexed String registration, String modelName, LocalDateTime departure,
                                 LocalDateTime arrival, long minutes, String status, long version) {
        public boolean canceled() { return "CANCELED".equalsIgnoreCase(status); }
    }

    /** Um registo de manutenção ({@code maintenance.record.*}): unicorns (manutenção em curso / vencida). */
    @Document("maintenance_activity")
    public record MaintenanceActivity(@Id String id, @Indexed String registration, String status,
                                      LocalDate completionDate, long version) {}

    /** Uma rota ({@code routes.route.*}): rotas compatíveis com uma aeronave (US203). */
    @Document("route_view")
    public record RouteDocument(@Id String id, String originIata, String destinationIata, Double distanceKm,
                                Integer estimatedFlightTimeMinutes, Double minimumRangeKm, Integer minimumCapacity,
                                String status, long version) {}
}
