package pt.isep.sidis.aisafe.maintenance.command.reference;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Cópia local (lado de escrita) de uma aeronave do Aircraft, com a versão do agregado de origem. */
@Entity
@Table(name = "aircraft_ref")
public class AircraftRef {

    @Id
    @Column(length = 20)
    private String registration;

    @Column(nullable = false, length = 60)
    private String modelName;

    @Column(nullable = false, length = 20)
    private String status;

    private long sourceVersion;

    protected AircraftRef() {}

    public AircraftRef(String registration, String modelName, String status, long sourceVersion) {
        this.registration = registration;
        update(modelName, status, sourceVersion);
    }

    public void update(String modelName, String status, long sourceVersion) {
        this.modelName = modelName;
        this.status = status;
        this.sourceVersion = sourceVersion;
    }

    public String getRegistration() { return registration; }
    public String getModelName() { return modelName; }
    public String getStatus() { return status; }
    public long getSourceVersion() { return sourceVersion; }
}
