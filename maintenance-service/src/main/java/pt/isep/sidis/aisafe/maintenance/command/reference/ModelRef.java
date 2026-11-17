package pt.isep.sidis.aisafe.maintenance.command.reference;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Cópia local (lado de escrita) de um modelo de aeronave do Aircraft (para validar os templates). */
@Entity
@Table(name = "model_ref")
public class ModelRef {

    @Id
    @Column(length = 60)
    private String modelName;

    @Column(length = 40)
    private String manufacturer;

    private long revision;

    protected ModelRef() {}

    public ModelRef(String modelName, String manufacturer, long revision) {
        this.modelName = modelName;
        update(manufacturer, revision);
    }

    public void update(String manufacturer, long revision) {
        this.manufacturer = manufacturer;
        this.revision = revision;
    }

    public String getModelName() { return modelName; }
    public String getManufacturer() { return manufacturer; }
    public long getRevision() { return revision; }
}
