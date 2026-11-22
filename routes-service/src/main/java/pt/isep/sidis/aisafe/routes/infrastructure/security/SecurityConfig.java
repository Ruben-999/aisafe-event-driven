package pt.isep.sidis.aisafe.routes.infrastructure.security;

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
import pt.isep.sidis.aisafe.routes.infrastructure.InstanceProperties;
import pt.isep.sidis.aisafe.routes.infrastructure.audit.AuditPrincipalCapture;

/**
 * RBAC (papéis do PSOFT) aplicado por URL, num único sítio. O papel SERVICE é dado às réplicas pares e aos
 * outros componentes (Aircraft, Airports e Flight Ops leem rotas), por mTLS ou chave de serviço.
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties({JwtProperties.class, InstanceProperties.class})
public class SecurityConfig {

    private static final String BO = "BACKOFFICE_OPERATOR";
    private static final String ATCC = "ATCC";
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
                        .requestMatchers(HttpMethod.POST, "/api/v1/routes").hasRole(ATCC)                                    // US110
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/routes/*").hasAnyRole(ATCC, BO)                         // US112
                        // Contratos usados por outros componentes (papel SERVICE, por mTLS)
                        .requestMatchers(HttpMethod.GET, "/api/v1/routes/stats/by-airport").hasAnyRole(BO)          // US210 (Airports)
                        .requestMatchers(HttpMethod.GET, "/api/v1/routes/compatible").hasAnyRole(ATCC, BO)         // US203 (Aircraft)
                        // Consultas: US111, US113 (também o Flight Ops), US114, US209, US214–US216
                        .requestMatchers(HttpMethod.GET, "/api/v1/routes/**").hasAnyRole(ATCC, BO)
                        .anyRequest().denyAll())
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .addFilterBefore(new JwtAuthenticationFilter(validator), UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new AuditPrincipalCapture(), JwtAuthenticationFilter.class)
                .build();
    }
}
