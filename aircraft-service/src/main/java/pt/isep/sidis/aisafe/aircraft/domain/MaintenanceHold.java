package pt.isep.sidis.aisafe.aircraft.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Uma manutenção que mantém a aeronave UNDER_MAINTENANCE (Saga com o Maintenance, Desenho §6.6). A aeronave só volta
 * a AVAILABLE quando já não tiver nenhum hold: assim a regra "não libertar enquanto houver outra manutenção em
 * curso" é local e exata, e libertar nunca falha (a conclusão não precisa de compensação).
 */
@Entity
@Table(name = "aircraft_maintenance_holds")
public class MaintenanceHold {

    @Id
    @Column(length = 36)
    private String maintenanceRecordId;

    @Column(nullable = false, length = 12)
    private String registration;

    @Column(nullable = false)
    private Instant since;

    protected MaintenanceHold() {}

    public MaintenanceHold(String maintenanceRecordId, String registration, Instant since) {
        this.maintenanceRecordId = maintenanceRecordId;
        this.registration = registration;
        this.since = since;
    }

    public String getMaintenanceRecordId() { return maintenanceRecordId; }
    public String getRegistration() { return registration; }
    public Instant getSince() { return since; }
}
