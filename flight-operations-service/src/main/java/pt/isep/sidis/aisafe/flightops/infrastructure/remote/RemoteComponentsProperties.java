package pt.isep.sidis.aisafe.flightops.infrastructure.remote;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * Réplicas dos outros componentes de que o Flight Ops depende (prefixo {@code aisafe.remote}).
 * Lista estática por componente: o balanceamento é feito do lado de quem chama (sem load balancer central).
 *
 * @param aircraft réplicas do Aircraft (aeronave, estado, lugares e alcance do modelo — US212, US213)
 * @param routes   réplicas do Routes (requisitos, duração, origem e destino da rota — US212)
 * @param airports réplicas do Airports (aeroporto operacional e modelos certificados — US212)
 */
@ConfigurationProperties(prefix = "aisafe.remote")
public record RemoteComponentsProperties(List<String> aircraft, List<String> routes, List<String> airports,
                                         Duration readTimeout) {

    public RemoteComponentsProperties {
        aircraft = clean(aircraft);
        routes = clean(routes);
        airports = clean(airports);
        if (readTimeout == null) readTimeout = Duration.ofSeconds(3);
    }

    private static List<String> clean(List<String> urls) {
        return urls == null ? List.of() : urls.stream().map(String::trim).filter(u -> !u.isEmpty())
                .map(u -> u.endsWith("/") ? u.substring(0, u.length() - 1) : u).toList();
    }
}
