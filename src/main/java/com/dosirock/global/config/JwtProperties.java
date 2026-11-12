package com.dosirock.global.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.Assert;

import java.time.Duration;

// application.yaml의 jwt 설정을 담는 객체
@ConfigurationProperties(prefix = "jwt") // application.yaml의 jwt 아래 값들을 JwtProperties의 같은 이름 필드에 연결
public record JwtProperties(
        String secretBase64, // 토큰 서명용 비밀키 (.env의 JWT_SECRET_BASE64)
        String issuer, // 토큰 발급자 이름 (application.yaml의 dosirock)
        String audience, // 토큰을 사용할 API (application.yaml의 dosirock-api)
        Duration accessTokenExpiration // Access 토큰 유효기간: 30분
) {

    // 생성자: 누락된 JWT 설정과 0 이하의 유효기간 거부
    public JwtProperties {
        Assert.hasText(secretBase64, "JWT_SECRET_BASE64 설정 필요");
        Assert.hasText(issuer, "JWT 발급자 설정 필요");
        Assert.hasText(audience, "JWT 대상 설정 필요");
        Assert.notNull(accessTokenExpiration, "Access 토큰 유효기간 설정 필요");
        Assert.isTrue(
                !accessTokenExpiration.isZero() && !accessTokenExpiration.isNegative(),
                "Access 토큰 유효기간은 0보다 큰 값 필요"
        );
    }
}
