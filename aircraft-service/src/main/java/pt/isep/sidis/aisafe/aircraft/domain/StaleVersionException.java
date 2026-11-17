package pt.isep.sidis.aisafe.aircraft.domain;

/** Optimistic locking: o cliente enviou uma versão que já não é a atual (→ 409). */
public class StaleVersionException extends RuntimeException {

    public StaleVersionException(String what, Object expected, Object actual) {
        super(what + " was modified by someone else (expected version " + expected + ", current " + actual + "). Reload it and retry.");
    }
}
