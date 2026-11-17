package pt.isep.sidis.aisafe.routes.application;

/**
 * Alteração a uma rota (US112), em forma de dados: atualização parcial dos detalhes e/ou mudança de estado.
 * É o comando reencaminhado para a réplica dona ({@code PATCH /internal/routes/{id}}). null = não alterar.
 */
public record RouteUpdate(Double minimumRangeKm, Integer minimumCapacity, Integer estimatedFlightTimeMinutes,
                          String status) {

    public boolean isEmpty() {
        return minimumRangeKm == null && minimumCapacity == null && estimatedFlightTimeMinutes == null && status == null;
    }
}
