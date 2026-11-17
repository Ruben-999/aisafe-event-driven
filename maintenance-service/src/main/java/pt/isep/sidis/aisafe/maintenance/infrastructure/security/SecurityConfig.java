package pt.isep.sidis.aisafe.maintenance.infrastructure.security;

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
import pt.isep.sidis.aisafe.maintenance.infrastructure.audit.AuditPrincipalCapture;
import pt.isep.sidis.aisafe.maintenance.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.maintenance.infrastructure.remote.RemoteComponentsProperties;
import pt.isep.sidis.aisafe.maintenance.infrastructure.tls.TlsClientProperties;

/**
 * RBAC (papéis do PSOFT) aplicado por URL, num único sítio. O papel SERVICE é dado às réplicas pares e aos
 * outros componentes, por mTLS ou chave de serviço (o Maintenance não expõe nada a outros componentes).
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
                        .requestMatchers("/internal/**").hasRole(SERVICE)
                        // Registos (US115a, US119, US217) — o monólito pedia o papel inexistente MAINTENANCE_MANAGER no GET por id
                        .requestMatchers(HttpMethod.POST, "/api/maintenance-records").hasAnyRole(TECH, SUPERVISOR)          // US115a
                        .requestMatchers(HttpMethod.PATCH, "/api/maintenance-records/*/complete").hasRole(TECH)            // US119
                        .requestMatchers(HttpMethod.PATCH, "/api/maintenance-records/*/component").hasAnyRole(TECH, SUPERVISOR) // US217
                        .requestMatchers(HttpMethod.GET, "/api/maintenance-records/ongoing").hasRole(SUPERVISOR)           // US219
                        .requestMatchers(HttpMethod.GET, "/api/maintenance-records/reports/turnaround-time").hasRole(SUPERVISOR) // US221
                        .requestMatchers(HttpMethod.GET, "/api/maintenance-records/reports/costs").hasRole(ATCC)           // US220
                        .requestMatchers(HttpMethod.GET, "/api/maintenance-records/fleet/maintenance-hours").hasRole(ATCC) // US117
                        .requestMatchers(HttpMethod.GET, "/api/maintenance-records/alerts").hasAnyRole(ATCC, SUPERVISOR)   // US222
                        .requestMatchers(HttpMethod.GET, "/api/maintenance-records/**").hasAnyRole(TECH, SUPERVISOR, ATCC) // US116, US218, por id
                        // Templates (US115): o PSOFT diz "Maintenance Technician"; o monólito usava Backoffice — aceitam-se os dois
                        .requestMatchers(HttpMethod.POST, "/api/maintenance-templates").hasAnyRole(TECH, BO)
                        .requestMatchers(HttpMethod.GET, "/api/maintenance-templates", "/api/maintenance-templates/*")
                            .hasAnyRole(TECH, SUPERVISOR, BO)
                        .requestMatchers(HttpMethod.GET, "/api/replica").hasAnyRole(ADMIN, BO, ATCC, SERVICE)
                        .anyRequest().denyAll())
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .addFilterBefore(new ServiceAuthenticationFilter(replica.serviceKey(), requireClientCert),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new JwtAuthenticationFilter(validator), ServiceAuthenticationFilter.class)
                .addFilterAfter(new AuditPrincipalCapture(), JwtAuthenticationFilter.class)
                .build();
    }
}
