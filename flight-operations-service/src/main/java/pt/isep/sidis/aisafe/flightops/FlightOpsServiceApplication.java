package pt.isep.sidis.aisafe.flightops;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * Componente Flight Operations do AISafe distribuído: voos agendados (particionados por réplica, com reencaminhamento
 * P2P), criados depois de validar a aeronave no Aircraft, a rota no Routes e os aeroportos no Airports, e
 * estatísticas de voos para esses componentes (substituem os JOINs do monólito).
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class FlightOpsServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(FlightOpsServiceApplication.class, args);
    }
}
