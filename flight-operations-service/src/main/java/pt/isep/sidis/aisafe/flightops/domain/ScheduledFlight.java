package pt.isep.sidis.aisafe.flightops.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Aggregate Root — voo agendado: uma aeronave atribuída a uma rota numa data/hora (US212, US213).
 *
 * <p><b>Particionado (sharding):</b> cada voo vive só na réplica que o criou ({@code homeReplica}); identidade UUID.
 * GETs noutras réplicas são reencaminhados aos pares.</p>
 *
 * <p>Aeronave e rota pertencem a outros componentes: guardam-se as identidades (matrícula, {@code routeId}) e um
 * snapshot do que é preciso depois — modelo da aeronave, origem, destino e duração estimada.</p>
 *
 * <p>Regra de sobreposição: a aeronave está ocupada no intervalo {@code [partida, partida + duração)}. O monólito só
 * comparava data e hora exatas; com a duração guardada, compara-se o intervalo inteiro.</p>
 */
@Entity
@Table(name = "scheduled_flights", indexes = @Index(columnList = "aircraftRegistration"))
public class ScheduledFlight {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, length = 20)
    private String aircraftRegistration;

    @Column(nullable = false, length = 50)
    private String aircraftModel;

    @Embedded
    private RouteSnapshot route;

    @Embedded
    private FlightSchedule schedule;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FlightStatus status;

    @Column(nullable = false, length = 50)
    private String homeReplica;

    @Column(nullable = false)
    private Instant createdAt;

    @Version
    private Long version; // optimistic locking

    protected ScheduledFlight() {} // JPA

    private ScheduledFlight(String id, String aircraftRegistration, String aircraftModel, RouteSnapshot route,
                            FlightSchedule schedule, Instant now, String homeReplica) {
        if (aircraftRegistration == null || aircraftRegistration.isBlank()) {
            throw new IllegalArgumentException("Aircraft registration is required.");
        }
        if (aircraftModel == null || aircraftModel.isBlank()) throw new IllegalArgumentException("Aircraft model is required.");
        if (route == null) throw new IllegalArgumentException("Route is required.");
        if (schedule == null) throw new IllegalArgumentException("Schedule is required.");
        if (now == null || homeReplica == null) throw new IllegalArgumentException("Creation data is required.");
        this.id = id;
        this.aircraftRegistration = aircraftRegistration.trim().toUpperCase();
        this.aircraftModel = aircraftModel;
        this.route = route;
        this.schedule = schedule;
        this.status = FlightStatus.SCHEDULED; // nasce SCHEDULED, como no monólito
        this.homeReplica = homeReplica;
        this.createdAt = now;
    }

    public static ScheduledFlight schedule(String aircraftRegistration, String aircraftModel, RouteSnapshot route,
                                           FlightSchedule schedule, Instant now, String homeReplica) {
        return new ScheduledFlight(UUID.randomUUID().toString(), aircraftRegistration, aircraftModel, route, schedule,
                now, homeReplica);
    }

    /** Dados iniciais com id determinístico (arrancar outra vez não duplica). */
    public static ScheduledFlight seed(String id, String aircraftRegistration, String aircraftModel, RouteSnapshot route,
                                       FlightSchedule schedule, String homeReplica) {
        return new ScheduledFlight(id, aircraftRegistration, aircraftModel, route, schedule, Instant.EPOCH, homeReplica);
    }

    /**
     * Muda o estado do voo. COMPLETED e CANCELED são finais; um voo IN_FLIGHT só pode terminar (COMPLETED).
     *
     * @throws FlightConflictException se a transição não for permitida (409)
     */
    public void changeStatus(FlightStatus newStatus) {
        if (newStatus == null) throw new IllegalArgumentException("New status is required.");
        if (newStatus == status) throw new FlightConflictException("Flight " + id + " is already " + status + ".");
        boolean allowed = switch (status) {
            case SCHEDULED, DELAYED -> true;
            case IN_FLIGHT -> newStatus == FlightStatus.COMPLETED;
            case COMPLETED, CANCELED -> false;
        };
        if (!allowed) {
            throw new FlightConflictException("Flight " + id + " cannot change from " + status + " to " + newStatus + ".");
        }
        this.status = newStatus;
    }

    public LocalDateTime departure() {
        return schedule.departure();
    }

    public LocalDateTime arrival() {
        return departure().plusMinutes(route.estimatedFlightTimeMinutes());
    }

    /**
     * Ocupa a aeronave num intervalo que se cruza com {@code [start, end)}? Os voos cancelados não ocupam.
     * Intervalos semiabertos: um voo que parte exatamente quando outro chega não se sobrepõe.
     */
    public boolean overlaps(LocalDateTime start, LocalDateTime end) {
        return status.occupiesAircraft() && start.isBefore(arrival()) && departure().isBefore(end);
    }

    public String getId() { return id; }

    public String getAircraftRegistration() { return aircraftRegistration; }

    public String getAircraftModel() { return aircraftModel; }

    public RouteSnapshot getRoute() { return route; }

    public FlightSchedule getSchedule() { return schedule; }

    public FlightStatus getStatus() { return status; }

    public String getHomeReplica() { return homeReplica; }

    public Instant getCreatedAt() { return createdAt; }

    public Long getVersion() { return version; }
}
