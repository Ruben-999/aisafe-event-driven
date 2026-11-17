package pt.isep.sidis.aisafe.routes.application.network;

import java.util.List;

/**
 * Padrão Strategy (como no monólito, US214): cada critério de ordenação da rede ativa é uma estratégia.
 * {@link #needsUsage()} diz se é preciso pedir ao Flight Ops o nº de voos de cada rota.
 */
public interface RouteSortStrategy {

    String key();

    boolean needsUsage();

    List<RouteUsage> sort(List<RouteUsage> routes);
}
