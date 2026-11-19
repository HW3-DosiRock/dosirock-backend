package com.dosirock;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 애플리케이션 기동과 헬스체크 응답 및 Swagger 공통 설정 검증
@SpringBootTest(properties = "springdoc.api-docs.enabled=true")
@AutoConfigureMockMvc
class DosirockApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    // 인증 없는 요청의 HTTP 200 응답과 error null 포함 여부 확인
    @Test
    @DisplayName("헬스 체크의 인증 없는 성공 응답")
    void 헬스_체크의_인증_없는_성공_응답() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"success":true,"data":{"status":"UP"},"error":null}
                        """, JsonCompareMode.STRICT));
    }

    // Swagger 문서의 인증 요구 여부, 성공 응답 스키마와 전체 JSON 예시 확인
    @Test
    @DisplayName("Swagger 문서의 헬스 체크 경로와 응답 예시")
    void Swagger_문서의_헬스_체크_경로와_응답_예시() throws Exception {
        String responseContent = "$.paths['/api/health'].get.responses['200'].content['application/json']";

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.type").value("http"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.bearerFormat").value("JWT"))
                .andExpect(jsonPath("$.security").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/health'].get.summary").value("헬스 체크"))
                .andExpect(jsonPath("$.paths['/api/health'].get.security").doesNotExist())
                .andExpect(jsonPath(responseContent + ".schema['$ref']")
                        .value("#/components/schemas/CommonResponseHealthResponse"))
                .andExpect(jsonPath(responseContent + ".example.success").value(true))
                .andExpect(jsonPath(responseContent + ".example.data.status").value("UP"))
                .andExpect(jsonPath(responseContent + ".example.error").hasJsonPath())
                .andExpect(jsonPath(responseContent + ".example.error").value(nullValue()))
                .andExpect(jsonPath("$.components.schemas.HealthResponse.properties.status.example").value("UP"));
    }

}
