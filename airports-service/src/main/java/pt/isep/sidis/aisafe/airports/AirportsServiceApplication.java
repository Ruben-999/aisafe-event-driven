package pt.isep.sidis.aisafe.airports;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * Componente Airports do AISafe distribuído: aeroportos, pistas, certificações de modelos, instalações, fotos,
 * horários e contactos. Aeroportos particionados por réplica (chave = código IATA), com reencaminhamento P2P dos
 * GET e execução das alterações na réplica dona.
 * Exclui o utilizador em memória do Spring Security: autenticação só por JWT (Auth) ou mTLS/chave (serviços).
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class AirportsServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AirportsServiceApplication.class, args);
    }
}
