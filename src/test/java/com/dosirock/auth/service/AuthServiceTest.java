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
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

// 실제 PostgreSQL에서 로그인, 토큰 회전(토큰 값이 바뀌고 이전 값이 거부되는 것), 세션 관리와 동시 요청 및 롤백 검증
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

    // 서비스 트랜잭션의 실제 UPDATE 반영에 사용할 JPA 객체
    @PersistenceContext
    private EntityManager entityManager;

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

    // === 토큰 재발급 ===

    // 기존 행과 세션 식별자 유지, 새 Refresh 토큰 해시 및 발급 후 7일 만료 확인
    @Test
    @DisplayName("같은 세션의 토큰 재발급과 해시 및 만료 시각 갱신")
    void 같은_세션의_토큰_재발급과_해시_및_만료_시각_갱신() throws Exception {
        TokenResponse first = authService.login(new LoginRequest(email, PASSWORD));
        RefreshToken previous = 저장된_세션();
        Instant refreshedAt = NOW.plusSeconds(60);
        when(clock.instant()).thenReturn(refreshedAt);

        TokenResponse renewed = authService.refresh(first.refreshToken());

        RefreshToken current = 저장된_세션();
        Claims claims = jwtTokenProvider.parseClaims(renewed.accessToken());
        assertThat(current.getId()).isEqualTo(previous.getId());
        assertThat(current.getSessionId()).isEqualTo(previous.getSessionId());
        assertThat(claims.getSubject()).isEqualTo(user.getId().toString());
        assertThat(claims.get("sid", String.class)).isEqualTo(current.getSessionId().toString());
        assertThat(renewed.refreshToken()).matches("[A-Za-z0-9_-]{43}");
        assertThat(Base64.getUrlDecoder().decode(renewed.refreshToken())).hasSize(32);
        assertThat(renewed.refreshToken()).isNotEqualTo(first.refreshToken());
        assertThat(current.getTokenHash()).isEqualTo(해시(renewed.refreshToken()));
        assertThat(current.getTokenHash()).isNotEqualTo(previous.getTokenHash());
        assertThat(current.getExpiresAt()).isEqualTo(refreshedAt.plusSeconds(7 * 24 * 60 * 60));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM refresh_tokens WHERE user_id = ?", Long.class, user.getId()
        )).isEqualTo(1L);
    }

    // 교체된 이전 토큰의 요청 거부와 현재 유효한 토큰 및 세션 유지 확인
    @Test
    @DisplayName("이전 Refresh 토큰 거부와 현재 토큰의 재발급 유지")
    void 이전_Refresh_토큰_거부와_현재_토큰의_재발급_유지() {
        TokenResponse first = authService.login(new LoginRequest(email, PASSWORD));
        TokenResponse renewed = authService.refresh(first.refreshToken());
        RefreshToken current = 저장된_세션();

        BusinessException exception = assertThrows(BusinessException.class, () ->
                authService.refresh(first.refreshToken()));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.AUTH_REFRESH_TOKEN_INVALID);
        assertThat(저장된_세션().getTokenHash()).isEqualTo(current.getTokenHash());
        assertThat(저장된_세션().getSessionId()).isEqualTo(current.getSessionId());
        authService.refresh(renewed.refreshToken());
    }

    // 만료 시각과 같은 순간 및 그 이후의 토큰 재발급 거부 확인
    @ParameterizedTest
    @ValueSource(longs = {0, 1})
    @DisplayName("Refresh 토큰 만료 시각부터 재발급 거부")
    void Refresh_토큰_만료_시각부터_재발급_거부(long secondsAfterExpiration) {
        TokenResponse first = authService.login(new LoginRequest(email, PASSWORD));
        RefreshToken previous = 저장된_세션();
        when(clock.instant()).thenReturn(previous.getExpiresAt().plusSeconds(secondsAfterExpiration));

        BusinessException exception = assertThrows(BusinessException.class, () ->
                authService.refresh(first.refreshToken()));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.AUTH_REFRESH_TOKEN_INVALID);
        assertThat(저장된_세션().getTokenHash()).isEqualTo(previous.getTokenHash());
    }

    // DB 시각 정밀도에 맞춘 만료 1마이크로초 전 재발급 허용 확인
    @Test
    @DisplayName("Refresh 토큰 만료 직전의 재발급 허용")
    void Refresh_토큰_만료_직전의_재발급_허용() {
        TokenResponse first = authService.login(new LoginRequest(email, PASSWORD));
        Instant refreshedAt = 저장된_세션().getExpiresAt().minusNanos(1_000);
        when(clock.instant()).thenReturn(refreshedAt);

        authService.refresh(first.refreshToken());

        assertThat(저장된_세션().getExpiresAt()).isEqualTo(refreshedAt.plusSeconds(7 * 24 * 60 * 60));
    }

    // 로그아웃으로 세션이 삭제된 토큰의 재발급 거부 확인
    @Test
    @DisplayName("로그아웃 후 Refresh 토큰 재발급 거부")
    void 로그아웃_후_Refresh_토큰_재발급_거부() {
        TokenResponse first = authService.login(new LoginRequest(email, PASSWORD));
        authService.logout(user.getId(), 저장된_세션().getSessionId());

        BusinessException exception = assertThrows(BusinessException.class, () ->
                authService.refresh(first.refreshToken()));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.AUTH_REFRESH_TOKEN_INVALID);
        assertThat(refreshTokenRepository.findByUserId(user.getId())).isEmpty();
    }

    // 새 로그인으로 교체된 이전 토큰과 미발급 토큰의 거부, 새 세션 유지 확인
    @Test
    @DisplayName("이전 로그인과 미발급 Refresh 토큰의 거부 및 현재 세션 유지")
    void 이전_로그인과_미발급_Refresh_토큰의_거부_및_현재_세션_유지() {
        TokenResponse first = authService.login(new LoginRequest(email, PASSWORD));
        authService.login(new LoginRequest(email, PASSWORD));
        RefreshToken current = 저장된_세션();

        for (String token : List.of(first.refreshToken(), "A".repeat(43))) {
            BusinessException exception = assertThrows(BusinessException.class, () -> authService.refresh(token));
            assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.AUTH_REFRESH_TOKEN_INVALID);
        }

        assertThat(저장된_세션().getTokenHash()).isEqualTo(current.getTokenHash());
        assertThat(저장된_세션().getSessionId()).isEqualTo(current.getSessionId());
    }

    // 실제 UPDATE 반영 뒤 실패를 발생시켜 기존 값 복구와 같은 토큰의 재시도 확인
    @Test
    @DisplayName("재발급 갱신 실패 시 기존 토큰과 세션 롤백 및 재시도")
    void 재발급_갱신_실패_시_기존_토큰과_세션_롤백_및_재시도() {
        TokenResponse first = authService.login(new LoginRequest(email, PASSWORD));
        RefreshToken previous = 저장된_세션();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));
        doAnswer(invocation -> {
            entityManager.flush();
            throw new DataIntegrityViolationException("토큰 갱신 실패");
        }).when(refreshTokenRepository).flush();

        assertThrows(DataIntegrityViolationException.class, () -> authService.refresh(first.refreshToken()));

        RefreshToken restored = 저장된_세션();
        assertThat(restored.getId()).isEqualTo(previous.getId());
        assertThat(restored.getSessionId()).isEqualTo(previous.getSessionId());
        assertThat(restored.getTokenHash()).isEqualTo(previous.getTokenHash());
        assertThat(restored.getExpiresAt()).isEqualTo(previous.getExpiresAt());

        reset(refreshTokenRepository);
        authService.refresh(first.refreshToken());
        assertThat(저장된_세션().getTokenHash()).isNotEqualTo(previous.getTokenHash());
    }

    // 두 요청의 사전 조회를 완료시킨 뒤 사용자 행 락 안의 토큰 재확인으로 한 건만 성공하는지 확인
    @Test
    @DisplayName("같은 Refresh 토큰의 동시 재발급에서 한 건만 성공")
    void 같은_Refresh_토큰의_동시_재발급에서_한_건만_성공() throws Exception {
        TokenResponse first = authService.login(new LoginRequest(email, PASSWORD));
        UUID sessionId = 저장된_세션().getSessionId();
        CountDownLatch userIdsRead = new CountDownLatch(2);

        // 두 트랜잭션이 모두 같은 이전 토큰으로 사용자를 찾은 뒤 락 획득 단계로 진행
        doAnswer(invocation -> {
            // 사전 조회만 실제 SQL로 수행하고 반환 직전 동기화, 이후 락과 재확인은 실제 Repository 사용
            Long userId = jdbcTemplate.queryForObject(
                    "SELECT user_id FROM refresh_tokens WHERE token_hash = ?",
                    Long.class, invocation.getArgument(0, String.class)
            );
            userIdsRead.countDown();
            if (!userIdsRead.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("동시 재발급 사전 조회 대기시간 초과");
            }
            return Optional.ofNullable(userId);
        }).when(refreshTokenRepository).findUserIdByTokenHash(해시(first.refreshToken()));

        ExecutorService executor = Executors.newFixedThreadPool(2);
        List<TokenResponse> successes = new ArrayList<>();
        List<BusinessException> failures = new ArrayList<>();
        try {
            // 서비스 프록시 호출마다 각 스레드의 독립된 트랜잭션 시작
            List<Future<TokenResponse>> requests = List.of(
                    executor.submit(() -> authService.refresh(first.refreshToken())),
                    executor.submit(() -> authService.refresh(first.refreshToken()))
            );
            for (Future<TokenResponse> request : requests) {
                try {
                    successes.add(request.get(15, TimeUnit.SECONDS));
                } catch (ExecutionException exception) {
                    assertThat(exception.getCause()).isInstanceOf(BusinessException.class);
                    failures.add((BusinessException) exception.getCause());
                }
            }
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(successes).hasSize(1);
        assertThat(failures).hasSize(1);
        assertThat(failures.get(0).getErrorCode()).isEqualTo(ErrorCode.AUTH_REFRESH_TOKEN_INVALID);
        assertThat(저장된_세션().getSessionId()).isEqualTo(sessionId);
        assertThat(저장된_세션().getTokenHash()).isEqualTo(해시(successes.get(0).refreshToken()));
        authService.refresh(successes.get(0).refreshToken());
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
