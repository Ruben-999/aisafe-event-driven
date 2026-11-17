package pt.isep.sidis.aisafe.maintenance.infrastructure.remote;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * Réplicas dos outros componentes de que o Maintenance depende (prefixo {@code aisafe.remote}).
 * Lista estática por componente: o balanceamento é feito do lado de quem chama (sem load balancer central).
 *
 * @param aircraft  réplicas do Aircraft (aeronave, modelo e estado — US115, US115a, US116, US119, US222)
 * @param flightOps réplicas do Flight Ops (horas de voo para os alertas, US222)
 */
@ConfigurationProperties(prefix = "aisafe.remote")
public record RemoteComponentsProperties(List<String> aircraft, List<String> flightOps, Duration readTimeout) {

    public RemoteComponentsProperties {
        aircraft = clean(aircraft);
        flightOps = clean(flightOps);
        if (readTimeout == null) readTimeout = Duration.ofSeconds(3);
    }

    private static List<String> clean(List<String> urls) {
        return urls == null ? List.of() : urls.stream().map(String::trim).filter(u -> !u.isEmpty())
                .map(u -> u.endsWith("/") ? u.substring(0, u.length() - 1) : u).toList();
    }
}
