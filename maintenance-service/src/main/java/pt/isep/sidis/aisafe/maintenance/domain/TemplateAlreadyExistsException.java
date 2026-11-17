package pt.isep.sidis.aisafe.maintenance.domain;

/** Já existe um template com este nome — 409. */
public class TemplateAlreadyExistsException extends RuntimeException {
    public TemplateAlreadyExistsException(String name) {
        super("A maintenance template named '" + name + "' already exists.");
    }
}
