package com.dosirock.global.security.jwt;

import com.dosirock.global.config.JwtProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.DecodingException;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.WeakKeyException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Spring 실행 없이 Access JWT의 발급과 서명, 필수 클레임 및 설정 검증
class JwtTokenProviderTest {

    // 운영에 사용하지 않는 64바이트 테스트 키, 긴 키도 HS256으로 발급하는지 확인
    private static final byte[] KEY_BYTES = "0123456789abcdef".repeat(4).getBytes(StandardCharsets.UTF_8);
    private static final String SECRET_BASE64 = Base64.getEncoder().encodeToString(KEY_BYTES);
    private static final String ISSUER = "dosirock";
    private static final String AUDIENCE = "dosirock-api";
    private static final Duration EXPIRATION = Duration.ofMinutes(30);
    private static final UUID SESSION_ID = UUID.fromString("12345678-1234-4234-8234-123456789abc");

    private final SecretKey secretKey = Keys.hmacShaKeyFor(KEY_BYTES);
    private final JwtTokenProvider jwtTokenProvider = new JwtTokenProvider(설정(SECRET_BASE64));

    // 사용자와 세션 식별자, 발급자와 대상, 30분 유효기간 및 HS256 서명 확인
    @Test
    @DisplayName("사용자와 세션 정보를 포함한 30분 Access JWT 발급")
    void 사용자와_세션_정보를_포함한_30분_Access_JWT_발급() {
        String token = jwtTokenProvider.createAccessToken(42L, SESSION_ID);

        Claims claims = jwtTokenProvider.parseClaims(token);

        assertThat(claims.getSubject()).isEqualTo("42");
        assertThat(claims.get("sid", String.class)).isEqualTo(SESSION_ID.toString());
        assertThat(claims.getIssuer()).isEqualTo(ISSUER);
        assertThat(claims.getAudience()).containsExactly(AUDIENCE);
        assertThat(Duration.between(claims.getIssuedAt().toInstant(), claims.getExpiration().toInstant()))
                .isEqualTo(EXPIRATION);
        assertThat(Jwts.parser().verifyWith(secretKey).build().parseSignedClaims(token).getHeader().getAlgorithm())
                .isEqualTo("HS256");
    }

    // 다른 서명키로 만든 JWT의 서명 검증 실패 확인
    @Test
    @DisplayName("다른 키로 서명한 토큰 거부")
    void 다른_키로_서명한_토큰_거부() {
        SecretKey otherKey = Jwts.SIG.HS256.key().build();
        String token = 유효한_토큰_생성기().signWith(otherKey, Jwts.SIG.HS256).compact();

        assertThatThrownBy(() -> jwtTokenProvider.parseClaims(token)).isInstanceOf(JwtException.class);
    }

    // 대기 없이 과거에 만료된 토큰을 만들어 만료 거부 확인
    @Test
    @DisplayName("만료된 Access 토큰 거부")
    void 만료된_Access_토큰_거부() {
        Instant now = Instant.now();
        String token = 유효한_토큰_생성기()
                .issuedAt(Date.from(now.minusSeconds(120)))
                .expiration(Date.from(now.minusSeconds(60)))
                .signWith(secretKey, Jwts.SIG.HS256)
                .compact();

        assertThatThrownBy(() -> jwtTokenProvider.parseClaims(token)).isInstanceOf(ExpiredJwtException.class);
    }

    // 같은 키로 서명해도 설정과 다른 발급자 또는 대상의 토큰 거부 확인
    @ParameterizedTest
    @CsvSource({"iss, other-service", "aud, other-api"})
    @DisplayName("발급자 또는 대상이 다른 토큰 거부")
    void 발급자_또는_대상이_다른_토큰_거부(String claimName, String value) {
        String token = 유효한_토큰_생성기().claim(claimName, value).signWith(secretKey, Jwts.SIG.HS256).compact();

        assertThatThrownBy(() -> jwtTokenProvider.parseClaims(token)).isInstanceOf(JwtException.class);
    }

    // 서명이 정상이어도 서비스에서 요구하는 클레임이 빠진 토큰 거부 확인
    @ParameterizedTest
    @ValueSource(strings = {"iss", "aud", "sub", "sid", "iat", "exp"})
    @DisplayName("필수 클레임이 없는 토큰 거부")
    void 필수_클레임이_없는_토큰_거부(String claimName) {
        String token = 유효한_토큰_생성기().claim(claimName, null).signWith(secretKey, Jwts.SIG.HS256).compact();

        assertThatThrownBy(() -> jwtTokenProvider.parseClaims(token)).isInstanceOf(JwtException.class);
    }

    // DB 사용자 ID 범위 밖이거나 숫자가 아닌 sub 값의 거부 확인
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-a-user", "9223372036854775808"})
    @DisplayName("사용자 ID 형식이 잘못된 토큰 거부")
    void 사용자_ID_형식이_잘못된_토큰_거부(String subject) {
        String token = 유효한_토큰_생성기().subject(subject).signWith(secretKey, Jwts.SIG.HS256).compact();

        assertThatThrownBy(() -> jwtTokenProvider.parseClaims(token)).isInstanceOf(JwtException.class);
    }

    // UUID가 아닌 값과 전체 UUID 형식이 아닌 축약형 세션 식별자의 거부 확인
    @ParameterizedTest
    @ValueSource(strings = {"not-a-session", "1-1-1-1-1"})
    @DisplayName("세션 식별자 형식이 잘못된 토큰 거부")
    void 세션_식별자_형식이_잘못된_토큰_거부(String sessionId) {
        String token = 유효한_토큰_생성기().claim("sid", sessionId).signWith(secretKey, Jwts.SIG.HS256).compact();

        assertThatThrownBy(() -> jwtTokenProvider.parseClaims(token)).isInstanceOf(JwtException.class);
    }

    // 동일한 서명키로 검증할 수 있어도 허용 목록 밖의 알고리즘 거부 확인
    @Test
    @DisplayName("허용하지 않은 HS384 알고리즘의 토큰 거부")
    void 허용하지_않은_HS384_알고리즘의_토큰_거부() {
        String token = 유효한_토큰_생성기().signWith(secretKey, Jwts.SIG.HS384).compact();

        assertThatThrownBy(() -> jwtTokenProvider.parseClaims(token)).isInstanceOf(JwtException.class);
    }

    // 서명이 없는 JWT의 거부 확인
    @Test
    @DisplayName("서명 없는 토큰 거부")
    void 서명_없는_토큰_거부() {
        String token = 유효한_토큰_생성기().compact();

        assertThatThrownBy(() -> jwtTokenProvider.parseClaims(token)).isInstanceOf(JwtException.class);
    }

    // JWT 문자열이 없을 때 JJWT의 인자 오류 전달 확인
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " ")
    @DisplayName("누락되거나 빈 토큰 거부")
    void 누락되거나_빈_토큰_거부(String token) {
        assertThatThrownBy(() -> jwtTokenProvider.parseClaims(token)).isInstanceOf(IllegalArgumentException.class);
    }

    // Header.Payload.Signature 구조가 아닌 문자열의 거부 확인
    @Test
    @DisplayName("잘못된 JWT 구조의 거부")
    void 잘못된_JWT_구조의_거부() {
        assertThatThrownBy(() -> jwtTokenProvider.parseClaims("not-a-jwt")).isInstanceOf(JwtException.class);
    }

    // Base64 형식이 아니거나 HS256의 최소 32바이트보다 짧은 서명키 거부 확인
    @Test
    @DisplayName("Base64 형식 오류와 짧은 서명키의 거부")
    void Base64_형식_오류와_짧은_서명키의_거부() {
        assertThatThrownBy(() -> new JwtTokenProvider(설정("YWJj$ZGVm")))
                .isInstanceOf(DecodingException.class);
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> new JwtTokenProvider(설정(shortKey))).isInstanceOf(WeakKeyException.class);
    }

    // 누락된 필수 설정과 0 이하의 Access 토큰 유효기간 거부 확인
    @Test
    @DisplayName("필수 JWT 설정 누락과 유효하지 않은 기간의 거부")
    void 필수_JWT_설정_누락과_유효하지_않은_기간의_거부() {
        assertThatThrownBy(() -> 설정(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JwtProperties(SECRET_BASE64, "", AUDIENCE, EXPIRATION))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JwtProperties(SECRET_BASE64, ISSUER, "", EXPIRATION))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JwtProperties(SECRET_BASE64, ISSUER, AUDIENCE, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JwtProperties(SECRET_BASE64, ISSUER, AUDIENCE, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JwtProperties(SECRET_BASE64, ISSUER, AUDIENCE, Duration.ofMinutes(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 발급 단계에서 잘못된 사용자 ID와 세션 식별자 누락 거부 확인
    @Test
    @DisplayName("잘못된 식별값의 Access 토큰 발급 거부")
    void 잘못된_식별값의_Access_토큰_발급_거부() {
        assertThatThrownBy(() -> jwtTokenProvider.createAccessToken(null, SESSION_ID))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jwtTokenProvider.createAccessToken(0L, SESSION_ID))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jwtTokenProvider.createAccessToken(42L, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 서명키만 바꾸어 정상 설정과 잘못된 키를 비교하기 위한 테스트 설정 생성
    private JwtProperties 설정(String secretBase64) {
        return new JwtProperties(secretBase64, ISSUER, AUDIENCE, EXPIRATION);
    }

    // 검증 대상 클레임만 바꿀 수 있도록 정상 토큰의 기본 정보 구성
    private JwtBuilder 유효한_토큰_생성기() {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject("42")
                .claim("sid", SESSION_ID.toString())
                .issuer(ISSUER)
                .audience().add(AUDIENCE).and()
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(EXPIRATION)));
    }
}
