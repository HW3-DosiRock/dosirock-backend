package com.dosirock.global.security.jwt;

import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.global.security.AuthenticatedUser;
import com.dosirock.global.security.SecurityExceptionHandler;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

// 요청의 Access JWT를 검증하고 토큰의 세션이 DB의 현재 로그인 세션과 같은지 확인하는 인증 필터
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    // Authorization 헤더에서 사용할 인증 방식 이름
    private static final String BEARER_SCHEME = "Bearer";

    // JWT의 서명, 만료와 사용자 및 세션 식별값 검증
    private final JwtTokenProvider jwtTokenProvider;
    // 사용자 ID와 세션 식별자, 만료 시각으로 현재 세션 확인
    private final RefreshTokenRepository refreshTokenRepository;
    // 필터의 인증 실패와 DB 조회 장애에 대한 공통 응답 작성
    private final SecurityExceptionHandler exceptionHandler;
    // 세션 만료 여부를 비교할 현재 시각
    private final Clock clock;
    // SecurityConfig의 공개 접근 규칙과 공유하는 필터 생략 조건
    private final RequestMatcher jwtBypassMatcher;

    // 공개 API와 Swagger 요청의 JWT 검증 생략
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return jwtBypassMatcher.matches(request);
    }

    // JWT와 현재 세션 검증 후 현재 요청의 인증 정보 등록
    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        try {
            // Authorization 헤더에서 Bearer 뒤의 토큰 문자열 추출
            String token = resolveBearerToken(request);
            // 토큰이 없으면 후속 접근 규칙에서 인증 필요 여부 판정
            if (token != null) {
                // 서명, 만료, 발급자와 대상 검증 후 JWT에 담긴 정보(Claims) 반환
                Claims claims = jwtTokenProvider.parseClaims(token);
                // sub: 사용자 ID 문자열을 DB 조회에 사용할 Long으로 변환
                Long userId = Long.valueOf(claims.getSubject());
                // sid: 로그인 세션 식별자 문자열을 UUID로 변환
                UUID sessionId = UUID.fromString(claims.get("sid", String.class));

                // 사용자 ID와 세션 식별자 일치, 현재 시각이 만료 시각 전인지 확인
                // 사용자 삭제는 FK 연쇄 삭제로 반영되므로 세션 조회 한 번으로 함께 확인
                if (!refreshTokenRepository.existsByUserIdAndSessionIdAndExpiresAtAfter(
                        userId, sessionId, clock.instant()
                )) {
                    // 종료되거나 만료된 세션의 인증 실패 처리
                    throw new BadCredentialsException("유효한 로그인 세션이 없습니다.");
                }

                // Controller의 @AuthenticationPrincipal로 전달할 사용자와 세션 정보
                AuthenticatedUser principal = new AuthenticatedUser(userId, sessionId);
                // 현재 요청의 인증 정보를 담을 빈 SecurityContext 생성
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                // 인증 완료 상태 등록, 비밀번호 미보관(null)과 역할 구분 없는 빈 권한 목록 사용
                context.setAuthentication(UsernamePasswordAuthenticationToken
                        .authenticated(
                                principal,
                                null,
                                List.of()
                        )
                );
                // 현재 요청 처리 스레드에서 인증 정보를 조회할 수 있도록 등록
                SecurityContextHolder.setContext(context);
            }
        } catch (JwtException | IllegalArgumentException | AuthenticationException exception) {
            // JWT 오류, 식별값 변환 오류와 세션 검증 실패 시 기존 인증 정보 제거
            SecurityContextHolder.clearContext();
            // invalid_token 헤더와 401 공통 응답 작성 후 요청 처리 종료
            exceptionHandler.commenceInvalidToken(
                    request, response, new BadCredentialsException("유효하지 않은 Access 토큰입니다.", exception)
            );
            return;
        } catch (DataAccessException exception) {
            // DB 장애는 자격 증명 오류인 401과 구분하여 500 처리
            SecurityContextHolder.clearContext();
            // 서버 로그에 원인 기록, 응답에는 내부 메시지 대신 고정 안내 사용
            exceptionHandler.handleServerError(response, exception);
            return;
        }

        // 인증 성공 또는 토큰 미제출 요청을 다음 필터로 전달
        // 이후 Controller 등의 예외를 이 필터의 인증 오류로 처리하지 않도록 try 밖에서 호출
        filterChain.doFilter(request, response);
    }

    // Bearer 토큰 추출, 미제출 또는 다른 인증 방식은 null 반환
    private String resolveBearerToken(HttpServletRequest request) {
        // Authorization 헤더 조회 (예: Bearer eyJ...)
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        // 헤더 누락 또는 빈 값은 Bearer 인증 미시도로 처리
        if (!StringUtils.hasText(authorization)) {
            return null;
        }

        // 인증 방식과 토큰을 구분하는 첫 공백 위치 조회
        int separatorIndex = authorization.indexOf(' ');
        // 공백 없는 Bearer는 토큰 누락 오류, 그 외 값은 인증 미시도로 처리
        if (separatorIndex < 0) {
            if (BEARER_SCHEME.equalsIgnoreCase(authorization)) {
                throw new BadCredentialsException("Bearer 토큰이 비어 있습니다.");
            }
            return null;
        }

        // 첫 공백 앞의 인증 방식 추출, Bearer의 대소문자는 구분하지 않음
        String scheme = authorization.substring(0, separatorIndex);
        // Basic 등 다른 인증 방식은 이 필터의 인증 대상에서 제외
        if (!BEARER_SCHEME.equalsIgnoreCase(scheme)) {
            return null;
        }

        // 첫 공백 뒤의 토큰 추출 및 앞뒤 공백 제거
        String token = authorization.substring(separatorIndex + 1).trim();
        // Bearer 뒤에 공백만 있는 경우 토큰 누락 오류 처리
        if (!StringUtils.hasText(token)) {
            throw new BadCredentialsException("Bearer 토큰이 비어 있습니다.");
        }
        return token;
    }
}
