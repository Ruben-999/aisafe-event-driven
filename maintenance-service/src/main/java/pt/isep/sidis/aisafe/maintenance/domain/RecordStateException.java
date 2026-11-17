package pt.isep.sidis.aisafe.maintenance.domain;

/** Operação incompatível com o estado ou a versão atual do registo (ex.: concluir duas vezes) — 409. */
public class RecordStateException extends RuntimeException {
    public RecordStateException(String message) {
        super(message);
    }
}
