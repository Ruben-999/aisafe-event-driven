package pt.isep.sidis.aisafe.maintenance.application;

/**
 * Nenhuma réplica de um componente de que este pedido depende respondeu (todas em baixo, timeout ou
 * circuito aberto). Vira 503 com uma mensagem explícita — degradação graciosa em vez de erro 500.
 */
public class DependencyUnavailableException extends RuntimeException {

    public DependencyUnavailableException(String component, String detail) {
        super("The " + component + " component is temporarily unavailable (" + detail + "). Please retry later.");
    }
}
