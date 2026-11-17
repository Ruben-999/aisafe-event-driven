package pt.isep.sidis.aisafe.flightops.domain;

/**
 * Ciclo de vida de um voo aprovado pelo cliente no PSOFT (fórum, conv. 006). Um voo nasce SCHEDULED; as transições
 * ficaram como funcionalidade futura no monólito e continuam fora do âmbito do Assignment 1.
 */
public enum FlightStatus {
    SCHEDULED, DELAYED, IN_FLIGHT, COMPLETED, CANCELED;

    /** Um voo cancelado não ocupa a aeronave nem conta para as estatísticas. */
    public boolean occupiesAircraft() {
        return this != CANCELED;
    }
}
