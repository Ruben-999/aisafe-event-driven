package pt.isep.sidis.aisafe.maintenance;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Componente Maintenance do AISafe distribuído: templates de manutenção (replicados em todas as réplicas) e registos
 * de manutenção (particionados por réplica, com reencaminhamento P2P e comandos na réplica dona). Abrir e concluir
 * uma manutenção são Sagas que mantêm o estado da aeronave coerente no componente Aircraft.
 * {@code @EnableAsync}: propagação dos templates · {@code @EnableScheduling}: anti-entropia dos templates.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableAsync
@EnableScheduling
public class MaintenanceServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(MaintenanceServiceApplication.class, args);
    }
}
