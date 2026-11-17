package pt.isep.sidis.aisafe.flightops.domain;

/**
 * O voo não pode ser criado no estado atual do sistema (409): aeronave indisponível, rota inativa, aeroporto não
 * operacional ou outro voo da mesma aeronave no mesmo intervalo.
 */
public class FlightConflictException extends RuntimeException {

    public FlightConflictException(String message) {
        super(message);
    }
}
