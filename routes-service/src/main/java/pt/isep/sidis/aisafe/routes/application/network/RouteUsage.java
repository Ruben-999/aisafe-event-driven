package pt.isep.sidis.aisafe.routes.application.network;

import pt.isep.sidis.aisafe.routes.application.RouteView;

/**
 * Rota ativa com o nº de voos agendados (popularidade, US214). {@code usageCount} é null quando a ordenação não
 * precisou dele (ordenar por distância não chama o Flight Ops).
 */
public record RouteUsage(RouteView route, Long usageCount) {}
