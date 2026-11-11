package com.dosirock.auth.service;

import com.dosirock.auth.domain.RefreshToken;
import com.dosirock.auth.domain.TermsAgreement;
import com.dosirock.auth.dto.LoginRequest;
import com.dosirock.auth.dto.TokenResponse;
import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.auth.repository.TermsAgreementRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.global.security.jwt.JwtTokenProvider;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

// 실제 PostgreSQL에서 로그인 인증, 토큰 저장과 세션 교체, 로그아웃 및 롤백 검증
@SpringBootTest
class AuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-11T08:00:00Z");
    private static final String PASSWORD = "Dosirock12!";

    @Autowired
    private AuthService authService;
    @Autowired
    private JwtTokenProvider jwtTokenProvider;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private TermsAgreementRepository termsAgreementRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private Clock clock;
    @MockitoSpyBean
    private UserRepository userRepository;
    @MockitoSpyBean
    private RefreshTokenRepository refreshTokenRepository;

    private String email;
    private User user;

    // 이메일이 겹치지 않는 BCrypt 계정과 토큰 발급 기준 시각 준비
    @BeforeEach
    void 로그인_계정과_시각_준비() {
        email = "auth-" + UUID.randomUUID() + "@example.com";
        when(clock.instant()).thenReturn(NOW);
        user = userRepository.saveAndFlush(
                new User(
                        email,
                        passwordEncoder.encode(PASSWORD),
                        "돌멩이1",
                        NOW.minusSeconds(60)
                )
        );
    }

    // 사용자 삭제 시 Refresh 토큰과 약관 동의 이력 함께 정리
    @AfterEach
    void 테스트_데이터_정리() {
        jdbcTemplate.update("DELETE FROM users WHERE email = ?", email);
    }

    // 이메일 정규화, 실제 비밀번호 인증, JWT 정보와 7일 만료 및 Refresh 해시 저장 확인
    @Test
    @DisplayName("이메일 정규화와 Access 토큰 및 Refresh 토큰 발급과 해시 저장")
    void 이메일_정규화와_Access_토큰_및_Refresh_토큰_발급과_해시_저장() throws NoSuchAlgorithmException {
        TokenResponse response = authService
                .login(new LoginRequest(" " + email.toUpperCase(Locale.ROOT) + " ", PASSWORD));

        RefreshToken saved = 저장된_세션();
        Claims claims = jwtTokenProvider.parseClaims(response.accessToken());

        assertThat(claims.getSubject()).isEqualTo(user.getId().toString());
        assertThat(claims.get("sid", String.class)).isEqualTo(saved.getSessionId().toString());
        assertThat(response.refreshToken()).matches("[A-Za-z0-9_-]{43}");
        assertThat(Base64.getUrlDecoder().decode(response.refreshToken())).hasSize(32);
        assertThat(saved.getTokenHash()).isEqualTo(해시(response.refreshToken()));
        assertThat(saved.getTokenHash()).isNotEqualTo(response.refreshToken());
        assertThat(saved.getExpiresAt()).isEqualTo(NOW.plusSeconds(7 * 24 * 60 * 60));
    }

    // 미가입과 비밀번호 불일치의 오류 코드 및 안내 문구 일치, 실패 시 세션 미생성 확인
    @Test
    @DisplayName("미가입과 비밀번호 불일치의 동일 로그인 실패")
    void 미가입과_비밀번호_불일치의_동일_로그인_실패() {
        BusinessException missingUser = assertThrows(BusinessException.class, () ->
                authService.login(new LoginRequest("missing-" + email, PASSWORD)
        ));
        BusinessException wrongPassword = assertThrows(BusinessException.class, () ->
                authService.login(new LoginRequest(email, "Wrong123!")
        ));

        assertThat(missingUser.getErrorCode()).isEqualTo(ErrorCode.AUTH_LOGIN_FAILED);
        assertThat(wrongPassword.getErrorCode()).isEqualTo(ErrorCode.AUTH_LOGIN_FAILED);
        assertThat(missingUser.getMessage()).isEqualTo(wrongPassword.getMessage());
        assertThat(refreshTokenRepository.findByUserId(user.getId())).isEmpty();
    }

    // 실패한 로그인으로 이미 로그인한 세션이 삭제되거나 교체되지 않는지 확인
    @Test
    @DisplayName("비밀번호 불일치 시 기존 로그인 세션 유지")
    void 비밀번호_불일치_시_기존_로그인_세션_유지() {
        authService.login(new LoginRequest(email, PASSWORD));
        RefreshToken previous = 저장된_세션();

        assertThrows(BusinessException.class, () ->
                authService.login(new LoginRequest(email, "Wrong123!"))
        );

        assertThat(저장된_세션().getSessionId()).isEqualTo(previous.getSessionId());
        assertThat(저장된_세션().getTokenHash()).isEqualTo(previous.getTokenHash());
    }

    // 새 로그인 시 세션, Access 토큰과 Refresh 토큰 교체 및 사용자별 한 행 유지 확인
    @Test
    @DisplayName("새 로그인 시 기존 세션 교체와 사용자별 한 행 유지")
    void 새_로그인_시_기존_세션_교체와_사용자별_한_행_유지() {
        TokenResponse first = authService.login(new LoginRequest(email, PASSWORD));
        RefreshToken previous = 저장된_세션();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));

        TokenResponse second = authService.login(new LoginRequest(email, PASSWORD));

        RefreshToken current = 저장된_세션();
        assertThat(current.getSessionId()).isNotEqualTo(previous.getSessionId());
        assertThat(current.getTokenHash()).isNotEqualTo(previous.getTokenHash());
        assertThat(second.accessToken()).isNotEqualTo(first.accessToken());
        assertThat(second.refreshToken()).isNotEqualTo(first.refreshToken());
        assertThat(current.getExpiresAt()).isEqualTo(NOW.plusSeconds(60 + 7 * 24 * 60 * 60));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ?", Long.class, user.getId()
        )).isEqualTo(1L);
    }

    // 기존 행 삭제 후 새 행 저장에 실패해도 이전 토큰과 세션이 함께 복구되는지 확인
    @Test
    @DisplayName("새 로그인 저장 실패 시 기존 세션과 토큰 롤백")
    void 새_로그인_저장_실패_시_기존_세션과_토큰_롤백() {
        authService.login(new LoginRequest(email, PASSWORD));
        RefreshToken previous = 저장된_세션();
        doThrow(new DataIntegrityViolationException("토큰 저장 실패"))
                .when(refreshTokenRepository).save(any(RefreshToken.class));

        assertThrows(DataIntegrityViolationException.class, () ->
                authService.login(new LoginRequest(email, PASSWORD)));

        assertThat(저장된_세션().getId()).isEqualTo(previous.getId());
        assertThat(저장된_세션().getSessionId()).isEqualTo(previous.getSessionId());
        assertThat(저장된_세션().getTokenHash()).isEqualTo(previous.getTokenHash());
        assertThat(저장된_세션().getExpiresAt()).isEqualTo(previous.getExpiresAt());

        reset(refreshTokenRepository);
        authService.login(new LoginRequest(email, PASSWORD));
        assertThat(저장된_세션().getSessionId()).isNotEqualTo(previous.getSessionId());
    }

    // 사용자 조회의 DB 장애가 로그인 정보 오류로 변환되지 않는지 확인
    @Test
    @DisplayName("인증 중 DB 장애의 시스템 오류 유지")
    void 인증_중_DB_장애의_시스템_오류_유지() {
        authService.login(new LoginRequest(email, PASSWORD));
        RefreshToken previous = 저장된_세션();
        doThrow(new DataAccessResourceFailureException("사용자 조회 실패"))
                .when(userRepository).findByEmail(email);

        InternalAuthenticationServiceException error = assertThrows(
                InternalAuthenticationServiceException.class,
                () -> authService.login(new LoginRequest(email, PASSWORD))
        );

        assertThat(error.getCause()).isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(저장된_세션().getSessionId()).isEqualTo(previous.getSessionId());
    }

    // 로그아웃 시 세션만 삭제하고 사용자 계정과 약관 동의 이력 유지 확인
    @Test
    @DisplayName("로그아웃의 세션 삭제와 계정 및 동의 이력 유지")
    void 로그아웃의_세션_삭제와_계정_및_동의_이력_유지() {
        TermsAgreement agreement = termsAgreementRepository.saveAndFlush(
                new TermsAgreement(
                        user,
                        true,
                        "1.0",
                        "1.0",
                        NOW
                )
        );
        authService.login(new LoginRequest(email, PASSWORD));
        UUID sessionId = 저장된_세션().getSessionId();

        authService.logout(user.getId(), sessionId);

        assertThat(refreshTokenRepository.findByUserId(user.getId())).isEmpty();
        assertThat(userRepository.existsById(user.getId())).isTrue();
        assertThat(termsAgreementRepository.existsById(agreement.getId())).isTrue();
    }

    // 새 로그인 이후 이전 세션의 로그아웃 요청으로 새 세션이 삭제되지 않는지 확인
    @Test
    @DisplayName("이전 세션의 로그아웃 요청 시 새 로그인 세션 유지")
    void 이전_세션의_로그아웃_요청_시_새_로그인_세션_유지() {
        authService.login(new LoginRequest(email, PASSWORD));
        UUID previousSessionId = 저장된_세션().getSessionId();
        authService.login(new LoginRequest(email, PASSWORD));
        RefreshToken current = 저장된_세션();

        authService.logout(user.getId(), previousSessionId);

        assertThat(저장된_세션().getSessionId()).isEqualTo(current.getSessionId());
        assertThat(저장된_세션().getTokenHash()).isEqualTo(current.getTokenHash());
    }

    // 이미 삭제한 세션의 로그아웃 재호출이 계정에 영향을 주지 않는지 확인
    @Test
    @DisplayName("이미 삭제된 세션의 로그아웃 재호출")
    void 이미_삭제된_세션의_로그아웃_재호출() {
        authService.login(new LoginRequest(email, PASSWORD));
        UUID sessionId = 저장된_세션().getSessionId();
        authService.logout(user.getId(), sessionId);

        authService.logout(user.getId(), sessionId);

        assertThat(refreshTokenRepository.findByUserId(user.getId())).isEmpty();
        assertThat(userRepository.existsById(user.getId())).isTrue();
    }

    // 계정 삭제 후 지연된 로그아웃 요청의 안전한 종료 확인
    @Test
    @DisplayName("삭제된 계정의 로그아웃 종료")
    void 삭제된_계정의_로그아웃_종료() {
        authService.login(new LoginRequest(email, PASSWORD));
        UUID sessionId = 저장된_세션().getSessionId();
        jdbcTemplate.update("DELETE FROM users WHERE id = ?", user.getId());

        authService.logout(user.getId(), sessionId);

        assertThat(refreshTokenRepository.findByUserId(user.getId())).isEmpty();
    }

    // 테스트 계정의 현재 세션 조회
    private RefreshToken 저장된_세션() {
        return refreshTokenRepository.findByUserId(user.getId()).orElseThrow();
    }

    // 응답의 Refresh 토큰 원문과 실제 저장된 SHA-256 해시의 일치 확인용 계산
    private String 해시(String rawToken) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(rawToken.getBytes(StandardCharsets.UTF_8)));
    }
}
