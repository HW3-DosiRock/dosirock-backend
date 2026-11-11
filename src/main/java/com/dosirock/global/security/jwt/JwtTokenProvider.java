package com.dosirock.global.security.jwt;

import com.dosirock.global.config.JwtProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import javax.crypto.SecretKey;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

// Access JWT 발급과 서명, 만료 및 필수 클레임 검증
@Component
public class JwtTokenProvider {

    // JWT에 현재 로그인 세션의 식별자를 담을 클레임 이름
    private static final String SESSION_ID_CLAIM = "sid";

    // JWT 서명키, 발급자, 대상과 유효기간 설정
    private final JwtProperties jwtProperties;

    // JWT 서명 생성과 검증에 사용할 서버 전용 비밀키
    private final SecretKey secretKey;

    // JWT 해석과 서명, 만료, 발급자 및 대상 검증용 JwtParser 객체
    private final JwtParser jwtParser;

    // 생성자: JWT 설정과 서명키, JwtParser 객체 준비
    public JwtTokenProvider(JwtProperties jwtProperties) {
        this.jwtProperties = jwtProperties;

        // Base64 설정값을 디코딩하여 HMAC 서명키로 한 번만 변환
        this.secretKey = Keys.hmacShaKeyFor(Decoders.BASE64.decode(jwtProperties.secretBase64()));

        // 토큰 검증마다 재생성하지 않도록 JwtParser 객체 준비
        this.jwtParser = Jwts.parser()
                .verifyWith(secretKey)

                // 기본 허용 목록을 비우고 이 서비스에서 발급하는 HS256만 허용
                .sig().clear().add(Jwts.SIG.HS256).and()

                // iss: 설정한 서비스가 발급한 토큰인지 확인
                .requireIssuer(jwtProperties.issuer())

                // aud: 이 백엔드 API를 대상으로 발급된 토큰인지 확인
                .requireAudience(jwtProperties.audience())
                .build();
    }

    // Access 토큰 생성: 사용자 ID와 현재 로그인 세션 식별자를 포함한 JWT 발급
    public String createAccessToken(Long userId, UUID sessionId) {
        Assert.isTrue(userId != null && userId > 0, "Access 토큰 발급에 유효한 사용자 ID 필요");
        Assert.notNull(sessionId, "Access 토큰 발급에 세션 식별자 필요");

        // Service 테스트의 Clock과 분리하고 JJWT 기본 파서와 같은 실제 시각 사용
        Instant now = Instant.now();

        return Jwts.builder()
                // sub: 사용자 ID
                .subject(String.valueOf(userId))

                // sid: DB의 현재 로그인 세션과 대조할 식별자
                .claim(SESSION_ID_CLAIM, sessionId.toString())

                // iss: 발급자, aud: 토큰을 사용할 API
                .issuer(jwtProperties.issuer())
                .audience().add(jwtProperties.audience()).and()

                // iat: 발급 시각, exp: 만료 시각
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(jwtProperties.accessTokenExpiration())))

                // 키 길이와 관계없이 발급과 검증의 알고리즘을 HS256으로 일치
                .signWith(secretKey, Jwts.SIG.HS256)
                .compact();
    }

    // JWT 검증 후 사용자와 세션 정보가 담긴 Claims 반환
    // 토큰 오류는 JwtException, null 또는 빈 문자열은 IllegalArgumentException 발생
    public Claims parseClaims(String token) {
        Claims claims = jwtParser.parseSignedClaims(token)
                .getPayload();

        validateClaims(claims);
        return claims;
    }

    // JJWT의 기본 검증에 포함되지 않는 필수 클레임과 식별값 형식 확인
    private void validateClaims(Claims claims) {
        // exp가 없는 토큰은 기본 파서에서 만료 검사를 생략하므로 존재 여부 별도 확인
        if (claims.getIssuedAt() == null || claims.getExpiration() == null) {
            throw new MalformedJwtException("JWT 발급 시각과 만료 시각 필요");
        }

        String subject = claims.getSubject();
        String sessionId = claims.get(SESSION_ID_CLAIM, String.class);
        if (!StringUtils.hasText(subject) || !StringUtils.hasText(sessionId)) {
            throw new MalformedJwtException("JWT 사용자 ID와 세션 식별자 필요");
        }

        try {
            // DB 사용자 ID로 사용할 양수 Long 값 확인
            if (Long.parseLong(subject) <= 0) {
                throw new IllegalArgumentException("양수 사용자 ID 필요");
            }

            // UUID.fromString이 허용하는 축약형을 제외하고 전체 UUID 표기 확인
            if (!UUID.fromString(sessionId).toString().equalsIgnoreCase(sessionId)) {
                throw new IllegalArgumentException("전체 UUID 세션 식별자 필요");
            }
        } catch (IllegalArgumentException e) {
            // 토큰 내부의 잘못된 값을 Filter에서 처리할 JWT 예외로 통일
            throw new MalformedJwtException("JWT 사용자 ID 또는 세션 식별자 형식 오류", e);
        }
    }
}
