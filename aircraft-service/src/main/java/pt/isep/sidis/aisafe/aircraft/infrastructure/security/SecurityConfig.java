package pt.isep.sidis.aisafe.aircraft.infrastructure.security;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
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
import pt.isep.sidis.aisafe.aircraft.infrastructure.audit.AuditPrincipalCapture;
import pt.isep.sidis.aisafe.aircraft.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.aircraft.infrastructure.remote.RemoteComponentsProperties;
import pt.isep.sidis.aisafe.aircraft.infrastructure.tls.TlsClientProperties;

/**
 * RBAC (papéis do PSOFT) aplicado por URL, num único sítio, para ser fácil de rever na defesa.
 * O papel SERVICE é dado às réplicas pares e aos outros componentes (mTLS ou chave de serviço).
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties({JwtProperties.class, ReplicaProperties.class, RemoteComponentsProperties.class,
        TlsClientProperties.class})
public class SecurityConfig {

    private static final String BO = "BACKOFFICE_OPERATOR";
    private static final String ATCC = "ATCC";
    private static final String TECH = "MAINTENANCE_TECHNICIAN";
    private static final String SUPERVISOR = "MAINTENANCE_SUPERVISOR";
    private static final String ADMIN = "ADMIN";
    private static final String SERVICE = ServiceAuthenticationFilter.SERVICE_ROLE;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, JwtTokenValidator validator,
                                           ReplicaProperties replica,
                                           @Value("${aisafe.security.require-client-cert:false}") boolean requireClientCert)
            throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Um 403/404 é enviado com sendError e o Tomcat reencaminha internamente para /error; esse
                        // reencaminhamento não pode cair no denyAll(), senão o cliente recebe 401 em vez de 403.
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.FORWARD).permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        // API interna: só réplicas pares (consultas ao shard local, replicação dos modelos)
                        .requestMatchers("/internal/**").hasRole(SERVICE)
                        // Modelos
                        .requestMatchers(HttpMethod.POST, "/api/aircraft-models").hasRole(BO)                         // US101/US202
                        .requestMatchers(HttpMethod.PATCH, "/api/aircraft-models/*/specifications").hasRole(BO)       // US201
                        .requestMatchers(HttpMethod.GET, "/api/aircraft-models/top-utilized").hasAnyRole(BO, ATCC)    // US204
                        .requestMatchers(HttpMethod.GET, "/api/aircraft-models", "/api/aircraft-models/*")
                            .hasAnyRole(BO, ATCC, TECH, SUPERVISOR, ADMIN, SERVICE)
                        // Aeronaves
                        .requestMatchers(HttpMethod.POST, "/api/aircrafts").hasAnyRole(BO, ATCC)                      // US102
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/operational-hours").hasAnyRole(ATCC, BO)     // US206
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts/*/compatible-routes").hasAnyRole(ATCC, BO)   // US203
                        .requestMatchers(HttpMethod.PATCH, "/api/aircrafts/*/status").hasAnyRole(BO, ATCC, SERVICE)   // US105
                        .requestMatchers(HttpMethod.GET, "/api/aircrafts", "/api/aircrafts/**")                      // US103/104/205
                            .hasAnyRole(BO, ATCC, TECH, SUPERVISOR, ADMIN, SERVICE)
                        .requestMatchers(HttpMethod.GET, "/api/replica").hasAnyRole(ADMIN, BO, ATCC, SERVICE)
                        .anyRequest().denyAll())
                // 401 quando não autenticado (em vez do 403 por omissão).
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .addFilterBefore(new ServiceAuthenticationFilter(replica.serviceKey(), requireClientCert),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new JwtAuthenticationFilter(validator), ServiceAuthenticationFilter.class)
                .addFilterAfter(new AuditPrincipalCapture(), JwtAuthenticationFilter.class)
                .build();
    }
}
