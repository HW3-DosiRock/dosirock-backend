package com.dosirock.global.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

// 별도 권한 제한 API 없이 Security의 권한 부족 응답 형식 검증
class SecurityExceptionHandlerTest {

    private final JsonMapper objectMapper = JsonMapper.builder().build();
    private final SecurityExceptionHandler handler = new SecurityExceptionHandler(objectMapper);

    // 내부 예외 메시지를 제외한 403 공통 응답과 null 필드 유지 확인
    @Test
    @DisplayName("권한 부족의 403 공통 응답과 내부 메시지 미노출")
    void 권한_부족의_403_공통_응답과_내부_메시지_미노출() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.handle(
                new MockHttpServletRequest(), response, new AccessDeniedException("internal-role-detail")
        );

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getCharacterEncoding()).isEqualTo("UTF-8");
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getHeader(HttpHeaders.WWW_AUTHENTICATE)).isNull();
        assertThat(objectMapper.readTree(response.getContentAsString())).isEqualTo(objectMapper.readTree("""
                {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_DENIED",
                "message":"접근 권한이 없습니다.","details":null}}
                """));
    }
}
