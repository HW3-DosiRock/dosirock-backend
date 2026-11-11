package com.dosirock.global.config;

import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import org.springframework.context.annotation.Configuration;

// Swagger Bearer 인증 방식 등록, 인증이 필요한 API에서만 적용
@SecurityScheme(
        name = "bearerAuth", // API의 @SecurityRequirement에서 참조할 인증 방식 이름
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT",
        description = "로그인 응답의 accessToken 입력, Bearer 접두사는 Swagger UI에서 자동 추가"
)
@Configuration
public class SwaggerConfig {
}
