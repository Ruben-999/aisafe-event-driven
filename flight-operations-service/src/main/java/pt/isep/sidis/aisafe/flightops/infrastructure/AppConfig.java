package pt.isep.sidis.aisafe.flightops.infrastructure;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** Relógio injetável (UTC; fixo nos testes) e documentação OpenAPI (/swagger-ui.html, /v3/api-docs). */
@Configuration
public class AppConfig {

    private static final String SCHEME = "bearerAuth";

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public OpenAPI flightOpsOpenApi() {
        return new OpenAPI()
                .info(new Info().title("AISafe — Flight Operations component").version("v1")
                        .description("Scheduled flights (sharded per replica; created after checking Aircraft, Routes and Airports and "
                                + "overlaps on every shard; GETs forwarded to peers) and flight statistics for the other components. "
                                + "Get a token from the Auth component (POST /api/v1/auth/login) and use the Authorize button. "
                                + "Headers X-Served-By / X-Partial-Result show the distributed behaviour."))
                .addSecurityItem(new SecurityRequirement().addList(SCHEME))
                .components(new Components().addSecuritySchemes(SCHEME,
                        new SecurityScheme().name(SCHEME).type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")));
    }
}
