package com.dosirock.global.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

// 비밀번호 해시와 HTTP 요청 접근 정책을 구성하는 보안 설정
@Configuration
public class SecurityConfig {

    // 회원가입 비밀번호 저장에 사용할 BCrypt 해시 생성기
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    // JWT 인증 적용 전까지 모든 요청을 허용하는 보안 필터 설정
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
