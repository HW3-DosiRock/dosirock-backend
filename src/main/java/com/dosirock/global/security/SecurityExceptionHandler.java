package com.dosirock.global.security;

import com.dosirock.global.exception.ErrorCode;
import com.dosirock.global.exception.ErrorResponse;
import com.dosirock.global.response.CommonResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

// Controller 진입 전 인증 실패, 권한 부족과 세션 조회 장애의 공통 오류 응답
// Security 필터 체인에서 막힌 요청은 Controller까지 오지 않아 GlobalExceptionHandler가 처리하지 못하므로 따로 작성
@Component
@RequiredArgsConstructor
public class SecurityExceptionHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    // 토큰 미제출과 로그인 실패의 기본 Bearer 인증 안내
    public static final String BEARER_CHALLENGE = "Bearer";
    // 제출된 Access 토큰의 만료, 위조 또는 종료된 세션 안내
    private static final String INVALID_TOKEN_CHALLENGE = BEARER_CHALLENGE + " error=\"invalid_token\"";

    private static final Logger log = LoggerFactory.getLogger(SecurityExceptionHandler.class);

    // CommonResponse를 JSON 응답으로 변환하는 Jackson 객체
    private final ObjectMapper objectMapper;

    // 인증 정보 없이 보호 API에 접근한 요청의 401 응답
    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException exception
    ) throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, BEARER_CHALLENGE);
        writeError(response, ErrorCode.AUTH_ACCESS_TOKEN_INVALID);
    }

    // 제출된 Access 토큰의 검증 실패에 대한 401 응답
    public void commenceInvalidToken(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException exception
    ) throws IOException {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, INVALID_TOKEN_CHALLENGE);
        writeError(response, ErrorCode.AUTH_ACCESS_TOKEN_INVALID);
    }

    // 인증된 사용자의 접근 권한 부족에 대한 403 응답
    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            AccessDeniedException exception
    ) throws IOException {
        writeError(response, ErrorCode.AUTH_ACCESS_DENIED);
    }

    // 세션 조회 DB 장애의 원인 기록과 내부 메시지를 제외한 500 응답
    public void handleServerError(HttpServletResponse response, DataAccessException exception) throws IOException {
        log.error("로그인 세션 조회 중 서버 오류 발생", exception);
        writeError(response, ErrorCode.INTERNAL_SERVER_ERROR);
    }

    // HTTP 상태와 UTF-8 JSON 공통 실패 응답 작성
    private void writeError(HttpServletResponse response, ErrorCode errorCode) throws IOException {
        response.setStatus(errorCode.getStatus().value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(
                response.getOutputStream(),
                CommonResponse.failure(ErrorResponse.of(errorCode))
        );
    }
}
