package pt.isep.sidis.aisafe.flightops.application;

/** A aeronave ou a rota indicada não existe no componente dono (404, como no monólito). */
public class UnknownReferenceException extends RuntimeException {

    public UnknownReferenceException(String message) {
        super(message);
    }
}
