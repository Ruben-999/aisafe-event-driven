package pt.isep.sidis.aisafe.airports.infrastructure.security;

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
import pt.isep.sidis.aisafe.airports.infrastructure.audit.AuditPrincipalCapture;
import pt.isep.sidis.aisafe.airports.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.airports.infrastructure.remote.RemoteComponentsProperties;
import pt.isep.sidis.aisafe.airports.infrastructure.tls.TlsClientProperties;

/**
 * RBAC (papéis do PSOFT) aplicado por URL, num único sítio. O papel SERVICE é dado às réplicas pares e aos
 * outros componentes (Routes e Flight Ops leem aeroportos), por mTLS ou chave de serviço.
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
                        .requestMatchers(HttpMethod.POST, "/api/airports").hasRole(BO)                                  // US106/US207
                        .requestMatchers(HttpMethod.POST, "/api/airports/*/certifications").hasAnyRole(BO, ATCC)        // US106a
                        .requestMatchers(HttpMethod.PATCH, "/api/airports/*/status").hasRole(BO)                        // US109
                        .requestMatchers(HttpMethod.POST, "/api/airports/*/facilities", "/api/airports/*/photos").hasRole(BO) // US207
                        .requestMatchers(HttpMethod.PATCH, "/api/airports/*/details").hasRole(BO)                       // US208
                        .requestMatchers(HttpMethod.GET, "/api/airports/statistics/busiest").hasRole(BO)                // US210
                        .requestMatchers(HttpMethod.GET, "/api/airports/grouped").hasAnyRole(BO, ATCC)                  // US211
                        .requestMatchers(HttpMethod.GET, "/api/airports", "/api/airports/*")                            // US107/US108
                            .hasAnyRole(BO, ATCC, TECH, SUPERVISOR, ADMIN, SERVICE)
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
