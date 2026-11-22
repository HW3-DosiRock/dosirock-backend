package com.dosirock.global.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 실제 Swagger 문서의 전체 태그 목록과 표시 순서 검증
@SpringBootTest(properties = "springdoc.api-docs.enabled=true")
@AutoConfigureMockMvc
class SwaggerConfigTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;

    // 운영 설정과 독립된 예상 목록으로 태그 누락과 중복 및 순서 변경 확인
    @Test
    @DisplayName("Swagger 전체 태그 목록과 표시 순서")
    void Swagger_전체_태그_목록과_표시_순서() throws Exception {
        String response = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        var document = objectMapper.readTree(response);
        List<String> tags = new ArrayList<>();
        document.path("tags").forEach(tag -> tags.add(tag.path("name").asString()));

        assertThat(tags).containsExactly(
                "이메일 인증",
                "회원가입",
                "로그인/로그아웃",
                "비밀번호 재설정",
                "마이페이지",
                "재료",
                "냉장고",
                "주간 계획",
                "레시피",
                "조리",
                "헬스 체크"
        );
    }
}
