package com.eshwarakhilesh.holdfast.shared;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class OpenApi {
  @Bean
  OpenAPI documentation() {
    return new OpenAPI()
        .info(
            new Info()
                .title("Holdfast API")
                .version("1.0.0")
                .description(
                    "Sign in with POST /api/session. Requests that change something also need the"
                        + " X-XSRF-TOKEN header with the value of the XSRF-TOKEN cookie."));
  }
}
