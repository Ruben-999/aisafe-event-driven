package pt.isep.sidis.aisafe.maintenance.application;

/** O componente Aircraft respondeu que a aeronave não existe (em nenhuma réplica) — 404 nas consultas. */
public class UnknownAircraftException extends RuntimeException {
    public UnknownAircraftException(String registration) {
        super("Aircraft " + registration + " does not exist in the Aircraft component.");
    }
}
