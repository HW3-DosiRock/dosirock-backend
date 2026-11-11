package com.dosirock.global.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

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
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                // 토큰 기반 인증 예정, 브라우저 세션에 의존하는 CSRF 보호 미사용
                .csrf(csrf -> csrf.disable())

                // 로그인 상태를 서버 세션에 저장하지 않음
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                // JWT 인증 적용 전까지 모든 경로에 인증 없이 접근 허용
                .authorizeHttpRequests(auth -> auth
                        .anyRequest().permitAll());

        return http.build();
    }
}
