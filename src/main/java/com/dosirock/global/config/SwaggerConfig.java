package com.dosirock.global.config;

import com.dosirock.auth.dto.EmailVerificationConfirmResponse;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.media.Schema;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

// Swagger Bearer 인증 방식과 목적별 인증 확인 응답 스키마 구성
@SecurityScheme(
        name = "bearerAuth", // API의 @SecurityRequirement에서 참조할 인증 방식 이름
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT",
        description = "로그인 응답의 accessToken 입력, Bearer 접두사는 Swagger UI에서 자동 추가"
)
@Configuration
public class SwaggerConfig {

    // SIGNUP의 회원가입 토큰 객체와 PASSWORD_RESET의 data: null 허용
    // OpenApiCustomizer: Controller에서 생성한 문서에 명시적인 스키마 조건 적용
    @Bean
    public OpenApiCustomizer emailVerificationConfirmResponseSchema() {
        return openApi -> {
            Schema<?> schema = openApi.getComponents().getSchemas()
                    .get(EmailVerificationConfirmResponse.class.getSimpleName());
            if (schema != null) {
                // OpenAPI 3.1 버전에서는 nullable 대신 object와 null 타입을 함께 지정, data가 객체 또는 null일 수 있다고 표시
                schema.setTypes(Set.of("object", "null"));
            }
        };
    }
}
