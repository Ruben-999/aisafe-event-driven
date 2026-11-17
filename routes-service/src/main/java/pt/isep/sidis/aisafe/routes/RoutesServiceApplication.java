package pt.isep.sidis.aisafe.routes;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * Componente Routes do AISafe distribuído: rotas entre aeroportos, histórico e rede de rotas.
 * Rotas particionadas por réplica (chave = id da rota), com reencaminhamento P2P dos GET e execução das
 * alterações na réplica dona. Aeroportos validados no componente Airports; popularidade pedida ao Flight Ops.
 * Exclui o utilizador em memória do Spring Security: autenticação só por JWT (Auth) ou mTLS/chave (serviços).
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class RoutesServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(RoutesServiceApplication.class, args);
    }
}
