package pt.isep.sidis.aisafe.auth.domain;

/** Papéis do sistema AISafe (iguais aos do monólito PSOFT). Vão no claim "role" do JWT. */
public enum Role {
    ADMIN, BACKOFFICE_OPERATOR, ATCC, MAINTENANCE_TECHNICIAN, MAINTENANCE_SUPERVISOR
}
