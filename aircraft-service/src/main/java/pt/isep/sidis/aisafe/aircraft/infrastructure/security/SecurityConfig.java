package pt.isep.sidis.aisafe.aircraft.infrastructure.security;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import pt.isep.sidis.aisafe.aircraft.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.aircraft.infrastructure.audit.AuditPrincipalCapture;

/**
 * RBAC (papéis do PSOFT) aplicado por URL, num único sítio, para ser fácil de rever na defesa.
 * O papel SERVICE é dado às réplicas pares e aos outros componentes (mTLS ou chave de serviço).
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties({JwtProperties.class, InstanceProperties.class})
public class SecurityConfig {

    private static final String BO = "BACKOFFICE_OPERATOR";
    private static final String ATCC = "ATCC";
    private static final String TECH = "MAINTENANCE_TECHNICIAN";
    private static final String SUPERVISOR = "MAINTENANCE_SUPERVISOR";
    private static final String ADMIN = "ADMIN";

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, JwtTokenValidator validator)
            throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Um 403/404 é enviado com sendError e o Tomcat reencaminha internamente para /error; esse
                        // reencaminhamento não pode cair no denyAll(), senão o cliente recebe 401 em vez de 403.
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.FORWARD).permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/admin/events/replay").hasRole("ADMIN")      // reconstruir projeções (§5.5)
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        // API interna: só réplicas pares (consultas ao shard local, replicação dos modelos)
                        // Modelos
                        .requestMatchers(HttpMethod.GET, "/api/v1/commands/*").authenticated()                     // estado de um comando (202)
                        .requestMatchers(HttpMethod.GET, "/api/v2/unicorns").hasAnyRole(ATCC, BO, ADMIN)              // humor dos aviões (v2)
                        .requestMatchers(HttpMethod.POST, "/api/v1/aircraft-models").hasRole(BO)                         // US101/US202
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/aircraft-models/*/specifications").hasRole(BO)       // US201
                        .requestMatchers(HttpMethod.GET, "/api/v1/aircraft-models/top-utilized").hasAnyRole(BO, ATCC)    // US204
                        .requestMatchers(HttpMethod.GET, "/api/v1/aircraft-models", "/api/v1/aircraft-models/*")
                            .hasAnyRole(BO, ATCC, TECH, SUPERVISOR, ADMIN)
                        // Aeronaves
                        .requestMatchers(HttpMethod.POST, "/api/v1/aircrafts").hasAnyRole(BO, ATCC)                      // US102
                        .requestMatchers(HttpMethod.GET, "/api/v1/aircrafts/operational-hours").hasAnyRole(ATCC, BO)     // US206
                        .requestMatchers(HttpMethod.GET, "/api/v1/aircrafts/*/compatible-routes").hasAnyRole(ATCC, BO)   // US203
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/aircrafts/*/status").hasAnyRole(BO, ATCC)   // US105
                        .requestMatchers(HttpMethod.GET, "/api/v1/aircrafts", "/api/v1/aircrafts/**")                      // US103/104/205
                            .hasAnyRole(BO, ATCC, TECH, SUPERVISOR, ADMIN)
                        .anyRequest().denyAll())
                // 401 quando não autenticado (em vez do 403 por omissão).
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .addFilterBefore(new JwtAuthenticationFilter(validator), UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new AuditPrincipalCapture(), JwtAuthenticationFilter.class)
                .build();
    }
}
