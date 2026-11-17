package pt.isep.sidis.aisafe.routes.domain;

/** Estado de uma rota (US112: desativar = passar a INACTIVE). Só as rotas ativas entram na rede (US214–US216). */
public enum RouteStatus {
    ACTIVE, INACTIVE;

    public static RouteStatus parse(String value) {
        try {
            return RouteStatus.valueOf(value == null ? "" : value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid route status '" + value + "' (must be ACTIVE or INACTIVE).");
        }
    }
}
