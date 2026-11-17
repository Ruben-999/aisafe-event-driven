package pt.isep.sidis.aisafe.aircraft.infrastructure.remote;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * Réplicas dos outros componentes de que o Aircraft depende (prefixo {@code aisafe.remote}).
 * Lista estática por componente: o balanceamento é feito do lado de quem chama (sem load balancer central).
 *
 * @param routes     réplicas do componente Routes (US203 — rotas compatíveis)
 * @param flightOps  réplicas do componente Flight Operations (US204, US206 — estatísticas de voos)
 */
@ConfigurationProperties(prefix = "aisafe.remote")
public record RemoteComponentsProperties(List<String> routes, List<String> flightOps, Duration readTimeout) {

    public RemoteComponentsProperties {
        routes = clean(routes);
        flightOps = clean(flightOps);
        if (readTimeout == null) readTimeout = Duration.ofSeconds(3);
    }

    private static List<String> clean(List<String> urls) {
        return urls == null ? List.of() : urls.stream().map(String::trim).filter(u -> !u.isEmpty())
                .map(u -> u.endsWith("/") ? u.substring(0, u.length() - 1) : u).toList();
    }
}
