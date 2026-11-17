package pt.isep.sidis.aisafe.airports.application;

/**
 * Port: o que o Airports sabe sobre os modelos de aeronave do componente Aircraft (US106a — certificar um modelo).
 * No A1 era um GET síncrono ao Aircraft; no A2 passa a ser uma cópia local alimentada pelos eventos
 * {@code aircraft.model.*}.
 */
public interface AircraftModelDirectory {

    /** Garante que o modelo existe e é desse fabricante; senão lança {@link IllegalStateException}. */
    void requireModel(String modelName, String manufacturer);
}
