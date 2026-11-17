package pt.isep.sidis.aisafe.airports.infrastructure.remote;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * Réplicas dos outros componentes de que o Airports depende (prefixo {@code aisafe.remote}).
 * Lista estática por componente: o balanceamento é feito do lado de quem chama (sem load balancer central).
 *
 * @param aircraft réplicas do Aircraft (US106a — validar o modelo a certificar)
 * @param routes   réplicas do Routes (US210 — nº de rotas por aeroporto)
 */
@ConfigurationProperties(prefix = "aisafe.remote")
public record RemoteComponentsProperties(List<String> aircraft, List<String> routes, Duration readTimeout) {

    public RemoteComponentsProperties {
        aircraft = clean(aircraft);
        routes = clean(routes);
        if (readTimeout == null) readTimeout = Duration.ofSeconds(3);
    }

    private static List<String> clean(List<String> urls) {
        return urls == null ? List.of() : urls.stream().map(String::trim).filter(u -> !u.isEmpty())
                .map(u -> u.endsWith("/") ? u.substring(0, u.length() - 1) : u).toList();
    }
}
