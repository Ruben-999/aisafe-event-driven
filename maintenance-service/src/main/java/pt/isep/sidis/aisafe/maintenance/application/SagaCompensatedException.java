package pt.isep.sidis.aisafe.maintenance.application;

/**
 * Uma Saga falhou num passo remoto (Aircraft em baixo ou a recusar) e as alterações locais já feitas foram
 * <b>compensadas</b> (registo cancelado ou reaberto). Devolve ao cliente o código do passo que falhou (503 ou 409)
 * e diz-lhe o que foi compensado.
 */
public class SagaCompensatedException extends RuntimeException {

    private final int status;
    private final String recordId;
    private final String compensation;

    public SagaCompensatedException(int status, String message, String recordId, String compensation) {
        super(message);
        this.status = status;
        this.recordId = recordId;
        this.compensation = compensation;
    }

    public int status() { return status; }
    public String recordId() { return recordId; }
    public String compensation() { return compensation; }
}
