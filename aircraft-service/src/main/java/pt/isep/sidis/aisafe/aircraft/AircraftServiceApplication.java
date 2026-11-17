package pt.isep.sidis.aisafe.aircraft;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Componente Aircraft do AISafe distribuído: modelos de aeronave (replicados em todas as réplicas) e
 * aeronaves (particionadas por réplica, com reencaminhamento P2P dos GET).
 * {@code @EnableAsync} — propagação dos modelos sem atrasar a resposta; {@code @EnableScheduling} — anti-entropia.
 * Exclui o utilizador em memória do Spring Security: a autenticação é só por JWT (Auth) ou mTLS/chave (serviços).
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableAsync
@EnableScheduling
public class AircraftServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AircraftServiceApplication.class, args);
    }
}
