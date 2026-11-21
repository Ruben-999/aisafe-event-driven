package pt.isep.sidis.aisafe.airports.command.reference;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Cópia local de um modelo de aeronave do Aircraft ({@code aircraft.model.*}), no lado de escrita (PostgreSQL),
 * porque serve para validar o comando de certificação (US106a). Só guarda o que o Airports precisa.
 *
 * @see AircraftModelReplicaProjector
 */
@Entity
@Table(name = "aircraft_model_ref")
public class AircraftModelRef {

    @Id
    @Column(name = "model_name", length = 100)
    private String modelName;

    @Column(nullable = false, length = 100)
    private String manufacturer;

    /** {@code aggregateVersion} do último evento aplicado (revisão do modelo no Aircraft). */
    @Column(name = "source_version", nullable = false)
    private long sourceVersion;

    protected AircraftModelRef() {}

    public AircraftModelRef(String modelName, String manufacturer, long sourceVersion) {
        this.modelName = modelName;
        this.manufacturer = manufacturer;
        this.sourceVersion = sourceVersion;
    }

    /** Aplica um evento mais recente; devolve {@code false} se for repetido ou atrasado. */
    public boolean update(String manufacturer, long version) {
        if (version <= sourceVersion) return false;
        this.manufacturer = manufacturer;
        this.sourceVersion = version;
        return true;
    }

    public String getModelName() { return modelName; }
    public String getManufacturer() { return manufacturer; }
    public long getSourceVersion() { return sourceVersion; }
}
