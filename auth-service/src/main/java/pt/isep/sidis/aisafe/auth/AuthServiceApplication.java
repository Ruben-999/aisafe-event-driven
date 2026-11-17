package pt.isep.sidis.aisafe.auth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Componente Auth do AISafe distribuído: utilizadores, login e emissão de JWT.
 * @EnableAsync — propagação das escritas para as réplicas pares sem atrasar a resposta ao cliente.
 * @EnableScheduling — anti-entropia periódica com os pares.
 * Exclui o utilizador em memória que o Spring Security cria por omissão (os utilizadores vêm da BD e o login é o nosso).
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableAsync
@EnableScheduling
public class AuthServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AuthServiceApplication.class, args);
    }
}
