package pt.isep.sidis.aisafe.flightops.command.reference;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Cópia local de uma aeronave do Aircraft ({@code aircraft.aircraft.*}). */
@Entity
@Table(name = "fo_aircraft_ref")
public class AircraftRef {

    @Id
    @Column(length = 20)
    private String registration;
    @Column(length = 60)
    private String modelName;
    private Integer seatingCapacity;
    @Column(length = 20)
    private String status;
    private long sourceVersion;

    protected AircraftRef() {}

    public AircraftRef(String registration, String modelName, Integer seatingCapacity, String status, long sourceVersion) {
        this.registration = registration;
        this.modelName = modelName;
        this.seatingCapacity = seatingCapacity;
        this.status = status;
        this.sourceVersion = sourceVersion;
    }

    public void update(String modelName, Integer seatingCapacity, String status, long sourceVersion) {
        this.modelName = modelName;
        this.seatingCapacity = seatingCapacity;
        this.status = status;
        this.sourceVersion = sourceVersion;
    }

    public String getRegistration() { return registration; }
    public String getModelName() { return modelName; }
    public Integer getSeatingCapacity() { return seatingCapacity; }
    public String getStatus() { return status; }
    public long getSourceVersion() { return sourceVersion; }
}
