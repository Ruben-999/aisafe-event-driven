package pt.isep.sidis.aisafe.flightops.command.reference;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Cópia local de uma rota do Routes ({@code routes.route.*}). */
@Entity
@Table(name = "fo_route_ref")
public class RouteRef {

    @Id
    @Column(length = 36)
    private String id;
    @Column(length = 3)
    private String originIata;
    @Column(length = 3)
    private String destinationIata;
    private Integer estimatedFlightTimeMinutes;
    private Double minimumRangeKm;
    private Integer minimumCapacity;
    @Column(length = 20)
    private String status;
    private long sourceVersion;

    protected RouteRef() {}

    public RouteRef(String id, String originIata, String destinationIata, Integer estimatedFlightTimeMinutes, Double minimumRangeKm, Integer minimumCapacity, String status, long sourceVersion) {
        this.id = id;
        this.originIata = originIata;
        this.destinationIata = destinationIata;
        this.estimatedFlightTimeMinutes = estimatedFlightTimeMinutes;
        this.minimumRangeKm = minimumRangeKm;
        this.minimumCapacity = minimumCapacity;
        this.status = status;
        this.sourceVersion = sourceVersion;
    }

    public void update(String originIata, String destinationIata, Integer estimatedFlightTimeMinutes, Double minimumRangeKm, Integer minimumCapacity, String status, long sourceVersion) {
        this.originIata = originIata;
        this.destinationIata = destinationIata;
        this.estimatedFlightTimeMinutes = estimatedFlightTimeMinutes;
        this.minimumRangeKm = minimumRangeKm;
        this.minimumCapacity = minimumCapacity;
        this.status = status;
        this.sourceVersion = sourceVersion;
    }

    public String getId() { return id; }
    public String getOriginIata() { return originIata; }
    public String getDestinationIata() { return destinationIata; }
    public Integer getEstimatedFlightTimeMinutes() { return estimatedFlightTimeMinutes; }
    public Double getMinimumRangeKm() { return minimumRangeKm; }
    public Integer getMinimumCapacity() { return minimumCapacity; }
    public String getStatus() { return status; }
    public long getSourceVersion() { return sourceVersion; }
}
