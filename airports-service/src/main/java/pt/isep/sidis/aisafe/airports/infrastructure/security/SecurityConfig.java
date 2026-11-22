package pt.isep.sidis.aisafe.airports.infrastructure.security;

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
import pt.isep.sidis.aisafe.airports.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.airports.infrastructure.audit.AuditPrincipalCapture;

/**
 * RBAC (papéis do PSOFT) aplicado por URL, num único sítio. O papel SERVICE é dado às réplicas pares e aos
 * outros componentes (Routes e Flight Ops leem aeroportos), por mTLS ou chave de serviço.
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
                        .requestMatchers(HttpMethod.GET, "/api/v1/commands/*").authenticated()                     // estado de um comando (202)
                        .requestMatchers(HttpMethod.POST, "/api/v1/airports").hasRole(BO)                                  // US106/US207
                        .requestMatchers(HttpMethod.POST, "/api/v1/airports/*/certifications").hasAnyRole(BO, ATCC)        // US106a
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/airports/*/status").hasRole(BO)                        // US109
                        .requestMatchers(HttpMethod.POST, "/api/v1/airports/*/facilities", "/api/v1/airports/*/photos").hasRole(BO) // US207
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/airports/*/details").hasRole(BO)                       // US208
                        .requestMatchers(HttpMethod.GET, "/api/v1/airports/statistics/busiest").hasRole(BO)                // US210
                        .requestMatchers(HttpMethod.GET, "/api/v1/airports/grouped").hasAnyRole(BO, ATCC)                  // US211
                        .requestMatchers(HttpMethod.GET, "/api/v1/airports", "/api/v1/airports/*")                            // US107/US108
                            .hasAnyRole(BO, ATCC, TECH, SUPERVISOR, ADMIN)
                        .anyRequest().denyAll())
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .addFilterBefore(new JwtAuthenticationFilter(validator), UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new AuditPrincipalCapture(), JwtAuthenticationFilter.class)
                .build();
    }
}
