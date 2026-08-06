package com.sec.alert.core.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {
    @Bean
    public OpenAPI platformOpenApi() {
        return new OpenAPI().info(new Info()
                .title("统一安全告警采集与 API 管理平台")
                .version("1.0.0")
                .description("MVP REST API 文档"));
    }
}
