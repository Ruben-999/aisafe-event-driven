package pt.isep.sidis.aisafe.flightops.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/**
 * Value Object — o que o voo precisa da rota, copiado do componente Routes no momento da criação. No monólito era um
 * {@code @ManyToOne FlightRoute}; agora a rota pertence a outro componente e guarda-se a identidade ({@code routeId})
 * mais um snapshot. Assim, as horas de voo (estatísticas para Aircraft e Maintenance) e a sobreposição de horários
 * calculam-se sem chamar o Routes, e um voo já agendado não muda se a rota for alterada depois.
 */
@Embeddable
public class RouteSnapshot {

    @Column(name = "route_id", nullable = false, length = 36)
    private String routeId;

    @Column(name = "origin_iata", nullable = false, length = 3)
    private String originIata;

    @Column(name = "destination_iata", nullable = false, length = 3)
    private String destinationIata;

    @Column(name = "estimated_flight_time_minutes", nullable = false)
    private Integer estimatedFlightTimeMinutes;

    protected RouteSnapshot() {} // JPA

    public RouteSnapshot(String routeId, String originIata, String destinationIata, Integer estimatedFlightTimeMinutes) {
        if (routeId == null || routeId.isBlank() || originIata == null || destinationIata == null) {
            throw new IllegalArgumentException("Route id, origin and destination are required.");
        }
        if (estimatedFlightTimeMinutes == null || estimatedFlightTimeMinutes <= 0) {
            throw new IllegalArgumentException("Estimated flight time must be positive.");
        }
        this.routeId = routeId;
        this.originIata = originIata.trim().toUpperCase();
        this.destinationIata = destinationIata.trim().toUpperCase();
        this.estimatedFlightTimeMinutes = estimatedFlightTimeMinutes;
    }

    public String routeId() { return routeId; }

    public String originIata() { return originIata; }

    public String destinationIata() { return destinationIata; }

    public int estimatedFlightTimeMinutes() { return estimatedFlightTimeMinutes; }
}
