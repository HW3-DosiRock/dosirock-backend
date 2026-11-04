package com.dosirock.global.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

// 인증 기능 적용 전까지 모든 요청을 허용하는 임시 설정
// spring-boot-starter-security 의존성만 있어도 모든 경로가 차단되고 임시 비밀번호가 발급되는 것을 막는 용도
// #6에서 JWT 필터와 경로별 허용 규칙으로 교체
@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                // 토큰 기반 인증 예정, 브라우저 세션에 의존하는 CSRF 보호 미사용
                .csrf(csrf -> csrf.disable())

                // 로그인 상태를 서버 세션에 저장하지 않음
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                .authorizeHttpRequests(auth -> auth
                        .anyRequest().permitAll());

        return http.build();
    }
}
