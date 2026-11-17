package pt.isep.sidis.aisafe.flightops.application;

import org.springframework.hateoas.server.core.Relation;
import pt.isep.sidis.aisafe.flightops.domain.ScheduledFlight;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * Representação de um voo agendado, tal como é devolvida pela API e trocada entre réplicas (/internal).
 * Campos do monólito ({@code routeID}, {@code originIATA}, {@code destIATA}) com nomes uniformes com o Routes.
 */
@Relation(collectionRelation = "scheduledFlights", itemRelation = "scheduledFlight")
public record FlightView(String id, String aircraftRegistration, String aircraftModel, String routeId,
                         String originIata, String destinationIata, LocalDate date, LocalTime time,
                         Integer estimatedFlightTimeMinutes, LocalDateTime arrival, String status, Long version,
                         String homeReplica, Instant createdAt) {

    public static FlightView of(ScheduledFlight f) {
        return new FlightView(f.getId(), f.getAircraftRegistration(), f.getAircraftModel(), f.getRoute().routeId(),
                f.getRoute().originIata(), f.getRoute().destinationIata(), f.getSchedule().date(), f.getSchedule().time(),
                f.getRoute().estimatedFlightTimeMinutes(), f.arrival(), f.getStatus().name(), f.getVersion(),
                f.getHomeReplica(), f.getCreatedAt());
    }

    public LocalDateTime departure() {
        return LocalDateTime.of(date, time);
    }

    public boolean canceled() {
        return "CANCELED".equals(status);
    }

    /** Mesma regra do domínio ({@code ScheduledFlight.overlaps}), para voos vindos de outros shards. */
    public boolean overlaps(LocalDateTime start, LocalDateTime end) {
        return !canceled() && start.isBefore(arrival) && departure().isBefore(end);
    }
}
