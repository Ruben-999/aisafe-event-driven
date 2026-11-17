package pt.isep.sidis.aisafe.flightops.infrastructure.security;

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
import pt.isep.sidis.aisafe.flightops.infrastructure.audit.AuditPrincipalCapture;
import pt.isep.sidis.aisafe.flightops.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.flightops.infrastructure.remote.RemoteComponentsProperties;
import pt.isep.sidis.aisafe.flightops.infrastructure.tls.TlsClientProperties;

/**
 * RBAC (papéis do PSOFT) aplicado por URL, num único sítio. O papel SERVICE é dado às réplicas pares e aos
 * outros componentes, por mTLS ou chave de serviço (as estatísticas são contratos para Aircraft, Routes e Maintenance).
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties({JwtProperties.class, ReplicaProperties.class, RemoteComponentsProperties.class,
        TlsClientProperties.class})
public class SecurityConfig {

    private static final String BO = "BACKOFFICE_OPERATOR";
    private static final String ATCC = "ATCC";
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
                        // Voos (US212, US213) — como no monólito, só o ATCC
                        .requestMatchers(HttpMethod.POST, "/api/scheduled-flights").hasRole(ATCC)
                        // Contratos de estatísticas: Aircraft (US204/206), Maintenance (US222), Routes (US214)
                        .requestMatchers(HttpMethod.GET, "/api/scheduled-flights/stats/**").hasAnyRole(ATCC, BO, SERVICE)
                        .requestMatchers(HttpMethod.GET, "/api/scheduled-flights", "/api/scheduled-flights/*").hasRole(ATCC)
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
