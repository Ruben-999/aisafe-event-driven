package pt.isep.sidis.aisafe.maintenance.infrastructure.security;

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
import pt.isep.sidis.aisafe.maintenance.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.maintenance.infrastructure.audit.AuditPrincipalCapture;

/**
 * RBAC (papéis do PSOFT) aplicado por URL, num único sítio. O papel SERVICE é dado às réplicas pares e aos
 * outros componentes, por mTLS ou chave de serviço (o Maintenance não expõe nada a outros componentes).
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
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/admin/events/replay").hasRole("ADMIN")      // reconstruir projeções (§5.5)
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        // Registos (US115a, US119, US217) — o monólito pedia o papel inexistente MAINTENANCE_MANAGER no GET por id
                        .requestMatchers(HttpMethod.GET, "/api/v1/commands/*").authenticated()                     // estado de um comando (202)
                        .requestMatchers(HttpMethod.POST, "/api/v1/maintenance-records").hasAnyRole(TECH, SUPERVISOR)          // US115a
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/maintenance-records/*/complete").hasRole(TECH)            // US119
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/maintenance-records/*/component").hasAnyRole(TECH, SUPERVISOR) // US217
                        .requestMatchers(HttpMethod.GET, "/api/v1/maintenance-records/ongoing").hasRole(SUPERVISOR)           // US219
                        .requestMatchers(HttpMethod.GET, "/api/v1/maintenance-records/reports/turnaround-time").hasRole(SUPERVISOR) // US221
                        .requestMatchers(HttpMethod.GET, "/api/v1/maintenance-records/reports/costs").hasRole(ATCC)           // US220
                        .requestMatchers(HttpMethod.GET, "/api/v1/maintenance-records/fleet/maintenance-hours").hasRole(ATCC) // US117
                        .requestMatchers(HttpMethod.GET, "/api/v1/maintenance-records/alerts").hasAnyRole(ATCC, SUPERVISOR)   // US222
                        .requestMatchers(HttpMethod.GET, "/api/v1/maintenance-records/**").hasAnyRole(TECH, SUPERVISOR, ATCC) // US116, US218, por id
                        // Templates (US115): o PSOFT diz "Maintenance Technician"; o monólito usava Backoffice — aceitam-se os dois
                        .requestMatchers(HttpMethod.POST, "/api/v1/maintenance-templates").hasAnyRole(TECH, BO)
                        .requestMatchers(HttpMethod.GET, "/api/v1/maintenance-templates", "/api/v1/maintenance-templates/*")
                            .hasAnyRole(TECH, SUPERVISOR, BO)
                        .anyRequest().denyAll())
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .addFilterBefore(new JwtAuthenticationFilter(validator), UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new AuditPrincipalCapture(), JwtAuthenticationFilter.class)
                .build();
    }
}
