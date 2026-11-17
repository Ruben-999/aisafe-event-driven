package pt.isep.sidis.aisafe.auth.infrastructure.security;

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
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import pt.isep.sidis.aisafe.auth.infrastructure.audit.AuditPrincipalCapture;
import pt.isep.sidis.aisafe.auth.infrastructure.peers.ReplicaProperties;
import pt.isep.sidis.aisafe.auth.infrastructure.tls.TlsClientProperties;

/**
 * RBAC do Auth. Utilizadores: JWT (ADMIN gere utilizadores; o login é público). Réplicas pares: papel SERVICE,
 * dado pelo certificado de cliente (mTLS) ou, só em desenvolvimento sem TLS, pela chave de serviço.
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties({JwtProperties.class, ReplicaProperties.class, TlsClientProperties.class})
public class SecurityConfig {

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, JwtTokenProvider tokenProvider,
                                           ReplicaProperties replicaProperties,
                                           @Value("${aisafe.security.require-client-cert:false}") boolean requireClientCert)
            throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // O reencaminhamento interno do Tomcat para /error (depois de um 403/404) não pode cair no
                        // denyAll(), senão o cliente recebe 401 em vez do código original.
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.FORWARD).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/login").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        .requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/api/auth/users", "/api/auth/users/**").hasRole("ADMIN")
                        .requestMatchers("/internal/**").hasRole(ServiceAuthenticationFilter.SERVICE_ROLE)
                        .anyRequest().denyAll())
                // 401 quando não autenticado (em vez do 403 por omissão).
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .addFilterBefore(new ServiceAuthenticationFilter(replicaProperties.serviceKey(), requireClientCert),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new JwtAuthenticationFilter(tokenProvider), ServiceAuthenticationFilter.class)
                .addFilterAfter(new AuditPrincipalCapture(), JwtAuthenticationFilter.class)
                .build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
