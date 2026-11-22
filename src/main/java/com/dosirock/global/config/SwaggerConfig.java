package com.dosirock.global.config;

import com.dosirock.auth.dto.EmailVerificationConfirmResponse;
import com.dosirock.cooking.dto.CookingCompletionResponse;
import com.dosirock.global.response.CommonResponse;
import com.dosirock.ingredient.dto.IngredientResponse;
import com.dosirock.inventory.dto.InventoryItemResponse;
import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.media.Schema;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.ParameterizedTypeReference;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

// Swagger Bearer 인증 방식과 응답 스키마 및 태그 순서 구성
@SecurityScheme(
        name = "bearerAuth", // API의 @SecurityRequirement에서 참조할 인증 방식 이름
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT",
        description = "로그인 응답의 accessToken 입력, Bearer 접두사는 Swagger UI에서 자동 추가"
)
@Configuration
public class SwaggerConfig {

    // Swagger UI의 태그 노출 순서 커스텀: 유저 플로우 순서로 두고 운영용은 뒤에 배치
    private static final List<String> TAG_ORDER = List.of(
            "이메일 인증", "회원가입", "로그인/로그아웃", "비밀번호 재설정", "마이페이지", "재료", "냉장고", "주간 계획", "레시피", "조리", "헬스 체크"
    );

    // Controller의 @Tag 선언 순서 대신 위에서 커스텀한 순서로 문서 노출
    @Bean
    public OpenApiCustomizer tagOrderCustomizer() {
        return openApi -> openApi.getTags().sort(
                Comparator.comparingInt(tag -> {
                    int order = TAG_ORDER.indexOf(tag.getName());
                    // 목록에 없는 태그는 맨 뒤에 배치
                    return order < 0 ? TAG_ORDER.size() : order;
                })
        );
    }

    // 저장된 JSON을 그대로 반환하는 완료 API에도 실제 공통 응답과 data 스키마 표시
    @Bean
    public OpenApiCustomizer cookingCompletionResponseSchema() {
        return openApi -> {
            // 공통 응답의 data 타입까지 문서에 반영하기 위한 제네릭 타입 정보 보관
            var type = new ParameterizedTypeReference<CommonResponse<CookingCompletionResponse>>() { };
            var resolved = ModelConverters.getInstance().resolveAsResolvedSchema(
                    new AnnotatedType(type.getType()).resolveAsRef(true)
            );
            openApi.getComponents().getSchemas().putAll(resolved.referencedSchemas);
            var operation = openApi.getPaths().get("/api/meal-plans/{mealPlanId}/days/{dayOfWeek}/complete");
            if (operation != null) {
                operation.getPost().getResponses().get("200").getContent()
                        .get("application/json").setSchema(resolved.schema);
            }
        };
    }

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

    // 재료와 냉장고 응답의 기본 재료 보관 방법에 null 허용
    @Bean
    public OpenApiCustomizer ingredientStorageMethodSchema() {
        return openApi -> {
            for (String schemaName : List.of(
                    IngredientResponse.class.getSimpleName(),
                    InventoryItemResponse.class.getSimpleName())
            ) {
                Schema<?> schema = openApi.getComponents().getSchemas().get(schemaName);
                if (schema != null) {
                    Schema<?> storageMethod = schema.getProperties().get("storageMethod");
                    // 타입에서 null을 허용해도 enum 목록에 없으면 거부되므로 허용값에도 null 추가
                    storageMethod.addEnumItemObject(null);
                }
            }
        };
    }
}
