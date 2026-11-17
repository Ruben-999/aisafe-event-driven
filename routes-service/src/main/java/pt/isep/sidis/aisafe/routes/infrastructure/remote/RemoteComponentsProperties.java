package pt.isep.sidis.aisafe.routes.infrastructure.remote;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * Réplicas dos outros componentes de que o Routes depende (prefixo {@code aisafe.remote}).
 * Lista estática por componente: o balanceamento é feito do lado de quem chama (sem load balancer central).
 *
 * @param airports  réplicas do Airports (US110 coordenadas e estado; US209/US216 validar aeroportos)
 * @param flightOps réplicas do Flight Ops (US214 — popularidade = nº de voos por rota)
 */
@ConfigurationProperties(prefix = "aisafe.remote")
public record RemoteComponentsProperties(List<String> airports, List<String> flightOps, Duration readTimeout) {

    public RemoteComponentsProperties {
        airports = clean(airports);
        flightOps = clean(flightOps);
        if (readTimeout == null) readTimeout = Duration.ofSeconds(3);
    }

    private static List<String> clean(List<String> urls) {
        return urls == null ? List.of() : urls.stream().map(String::trim).filter(u -> !u.isEmpty())
                .map(u -> u.endsWith("/") ? u.substring(0, u.length() - 1) : u).toList();
    }
}
