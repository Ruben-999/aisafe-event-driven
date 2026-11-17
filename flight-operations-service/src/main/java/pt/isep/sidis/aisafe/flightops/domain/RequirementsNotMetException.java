package pt.isep.sidis.aisafe.flightops.domain;

/**
 * A aeronave não serve para esta rota (422): alcance ou lugares abaixo dos requisitos da rota, ou modelo não
 * certificado num dos aeroportos.
 */
public class RequirementsNotMetException extends RuntimeException {

    public RequirementsNotMetException(String message) {
        super(message);
    }
}
