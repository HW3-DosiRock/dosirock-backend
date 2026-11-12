package com.dosirock.global.config;

import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.global.security.SecurityExceptionHandler;
import com.dosirock.global.security.jwt.JwtAuthenticationFilter;
import com.dosirock.global.security.jwt.JwtTokenProvider;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.time.Clock;

// 비밀번호 해시와 HTTP 요청 접근 정책을 구성하는 보안 설정
@Configuration
public class SecurityConfig {

    // 회원가입 비밀번호 저장과 로그인 비밀번호 검증에 사용할 BCrypt 해시 처리
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    // 이메일 사용자 조회와 BCrypt 비밀번호 비교를 수행하는 로그인 인증 구성
    @Bean
    public AuthenticationManager authenticationManager(
            UserDetailsService userDetailsService,
            PasswordEncoder passwordEncoder
    ) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        // 미가입 오류를 숨기고 시간 차이를 완화하는 Provider 기본 처리 유지
        return new ProviderManager(provider);
    }

    // HTTP 요청의 보안 필터 체인 구성
    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtTokenProvider jwtTokenProvider,
            RefreshTokenRepository refreshTokenRepository,
            SecurityExceptionHandler exceptionHandler,
            Clock clock
    ) throws Exception {
        // 인증 없이 접근을 허용하고 JWT 필터도 실행하지 않을 공개 요청 조건
        // PathPatternRequestMatcher.pathPattern(메서드, 경로): 해당 메서드와 경로의 요청을 선택, 메서드 생략 시 모든 메서드 허용
        // OrRequestMatcher: 나열한 조건 중 하나라도 일치하면 공개 요청으로 판단
        // 이 객체 하나를 아래 permitAll과 JwtAuthenticationFilter의 필터 생략 판단에 함께 사용해 두 기준의 불일치 방지
        RequestMatcher publicRequestMatcher = new OrRequestMatcher(
                PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/auth/signup"),
                PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/auth/login"),
                PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/auth/refresh"),
                PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/auth/email-verifications"),
                PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/auth/email-verifications/confirm"),
                PathPatternRequestMatcher.pathPattern(HttpMethod.POST, "/api/auth/password-reset"),
                PathPatternRequestMatcher.pathPattern(HttpMethod.GET, "/api/health"),
                PathPatternRequestMatcher.pathPattern("/swagger-ui.html"),
                PathPatternRequestMatcher.pathPattern("/swagger-ui/**"),
                PathPatternRequestMatcher.pathPattern("/v3/api-docs/**"),
                // 오류 응답 전달 경로의 접근을 허용하여 원래 오류가 인증 오류(401)로 바뀌는 상황 방지
                PathPatternRequestMatcher.pathPattern("/error")
        );

        http
                // Authorization 헤더의 토큰 인증을 사용하므로 쿠키 기반 CSRF 보호 미사용
                .csrf(csrf -> csrf.disable())

                // 요청의 인증 정보를 HTTP 세션에 저장하지 않음
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                // 로그아웃은 기본 /logout 경로 대신 AuthController에서 처리
                .logout(logout -> logout.disable())

                // 공개 경로 외 요청의 인증 필수, 오류 응답의 내부 전달 허용
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(publicRequestMatcher).permitAll()
                        .anyRequest().authenticated())

                // 인증 실패의 401과 권한 부족의 403 공통 응답 연결
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint(exceptionHandler)
                        .accessDeniedHandler(exceptionHandler))

                // 서블릿 필터 자동 중복 등록을 피하도록 직접 생성 후 보안 체인에만 등록
                .addFilterBefore(
                        new JwtAuthenticationFilter(
                                jwtTokenProvider, refreshTokenRepository, exceptionHandler, clock, publicRequestMatcher
                        ),
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }
}
