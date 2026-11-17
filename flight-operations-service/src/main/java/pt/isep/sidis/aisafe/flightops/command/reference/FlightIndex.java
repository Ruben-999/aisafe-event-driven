package pt.isep.sidis.aisafe.flightops.command.reference;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Voo → matrícula (dos eventos {@code flightops.flight.*}): a chave de partição de um PATCH, sem precisar do lado de leitura. */
@Entity
@Table(name = "fo_flight_index")
public class FlightIndex {

    @Id
    @Column(length = 36)
    private String flightId;
    @Column(length = 20)
    private String registration;
    private long sourceVersion;

    protected FlightIndex() {}

    public FlightIndex(String flightId, String registration, long sourceVersion) {
        this.flightId = flightId;
        this.registration = registration;
        this.sourceVersion = sourceVersion;
    }

    public void update(String registration, long sourceVersion) {
        this.registration = registration;
        this.sourceVersion = sourceVersion;
    }

    public String getFlightId() { return flightId; }
    public String getRegistration() { return registration; }
    public long getSourceVersion() { return sourceVersion; }
}
