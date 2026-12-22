package com.dabk.revenueassurance.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI revenueAssuranceOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("AI Merchant Revenue Assurance API")
                        .version("v1.0.0")
                        .description("Deterministic Backend (Hack4Biz Round 2 - Topic 2). "
                                + "Reads revenue_assurance.sqlite strictly in read-only mode (mode=ro).")
                        .license(new License().name("MIT").url("https://opensource.org/licenses/MIT")));
    }
}
