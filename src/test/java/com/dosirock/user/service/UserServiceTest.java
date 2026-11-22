package com.dosirock.user.service;

import com.dosirock.auth.domain.EmailVerification;
import com.dosirock.auth.domain.RefreshToken;
import com.dosirock.auth.domain.TermsAgreement;
import com.dosirock.auth.domain.VerificationPurpose;
import com.dosirock.auth.dto.LoginRequest;
import com.dosirock.auth.dto.TokenResponse;
import com.dosirock.auth.repository.EmailVerificationRepository;
import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.auth.repository.TermsAgreementRepository;
import com.dosirock.auth.service.AuthService;
import com.dosirock.cooking.domain.CookingRecord;
import com.dosirock.cooking.domain.CookingRecordIngredient;
import com.dosirock.cooking.domain.CookingRecordMenu;
import com.dosirock.cooking.repository.CookingRecordRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.idempotency.domain.IdempotencyKey;
import com.dosirock.idempotency.domain.IdempotencyOperation;
import com.dosirock.idempotency.repository.IdempotencyKeyRepository;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.domain.InventoryItem;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.mealplan.domain.MealPlan;
import com.dosirock.mealplan.domain.MealPlanDay;
import com.dosirock.mealplan.domain.MealPlanDayType;
import com.dosirock.mealplan.domain.MealPlanUsageCount;
import com.dosirock.mealplan.domain.MealPlanUsageScope;
import com.dosirock.mealplan.repository.MealPlanRepository;
import com.dosirock.mealplan.repository.MealPlanUsageCountRepository;
import com.dosirock.price.domain.CostEstimationStatus;
import com.dosirock.user.domain.User;
import com.dosirock.user.dto.UserDiningOutCostUpdateRequest;
import com.dosirock.user.dto.UserNicknameUpdateRequest;
import com.dosirock.user.dto.UserPasswordChangeRequest;
import com.dosirock.user.dto.UserResponse;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

// 실제 PostgreSQL에서 내 정보 변경과 회원 탈퇴, 세션 재확인과 동시 변경 및 트랜잭션 롤백 검증
@SpringBootTest
class UserServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-13T00:00:00Z");
    private static final String CURRENT_PASSWORD = "Current123!";
    private static final String NEW_PASSWORD = "Changed123!";
    // 탈퇴 전 이용 데이터로 저장할 주간 계획의 시작일(월요일)과 이용 횟수 집계 날짜
    private static final LocalDate WEEK_START = LocalDate.of(2026, 11, 16);

    @Autowired
    private UserService userService;
    @Autowired
    private AuthService authService;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private InventoryItemRepository inventoryItemRepository;
    @Autowired
    private MealPlanRepository mealPlanRepository;
    @Autowired
    private MealPlanUsageCountRepository mealPlanUsageCountRepository;
    @Autowired
    private CookingRecordRepository cookingRecordRepository;
    @Autowired
    private EmailVerificationRepository emailVerificationRepository;
    @Autowired
    private TermsAgreementRepository termsAgreementRepository;
    @Autowired
    private IdempotencyKeyRepository idempotencyKeyRepository;
    @PersistenceContext
    private EntityManager entityManager;

    @MockitoBean
    private Clock clock;
    @MockitoSpyBean
    private UserRepository userRepository;
    @MockitoSpyBean
    private RefreshTokenRepository refreshTokenRepository;

    private User user;
    private User otherUser;
    private String email;
    private String otherEmail;
    private String originalPasswordHash;
    private UUID sessionId;
    private TokenResponse tokens;
    // 테스트 시작 전 탈퇴 통계의 최대 id, 사용자와 연결되지 않은 통계에서 이보다 큰 id만 이번 테스트의 결과로 확인하고 정리
    private long withdrawalLogBaseline;

    // 서로 다른 두 계정과 변경 대상 계정의 로그인 세션을 실제 커밋한 상태로 준비
    @BeforeEach
    void 계정과_현재_세션_준비() {
        when(clock.instant()).thenReturn(NOW);
        email = "mypage-" + UUID.randomUUID() + "@example.com";
        otherEmail = "other-" + email;
        originalPasswordHash = passwordEncoder.encode(CURRENT_PASSWORD);
        user = userRepository.saveAndFlush(
                new User(email,
                        originalPasswordHash,
                        "돌멩이1",
                        NOW.minusSeconds(600)
                )
        );
        otherUser = userRepository.saveAndFlush(
                new User(
                        otherEmail,
                        originalPasswordHash,
                        "다른돌멩이",
                        NOW
                )
        );
        tokens = authService.login(new LoginRequest(email, CURRENT_PASSWORD));
        sessionId = refreshTokenRepository.findByUserId(user.getId()).orElseThrow().getSessionId();
        withdrawalLogBaseline = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(id), 0) FROM user_withdrawal_logs", Long.class);
    }

    // 별도 스레드에서 커밋한 변경까지 테스트 계정과 인증 이력, 생성한 탈퇴 통계 기준으로 정리
    @AfterEach
    void 테스트_계정과_세션_정리() {
        jdbcTemplate.update("DELETE FROM users WHERE email IN (?, ?)", email, otherEmail);
        jdbcTemplate.update("DELETE FROM email_verifications WHERE email IN (?, ?)", email, otherEmail);
        jdbcTemplate.update("DELETE FROM user_withdrawal_logs WHERE id > ?", withdrawalLogBaseline);
    }

    // 호출한 변경 작업의 트랜잭션 없는 사용자 락 요청 거부 검증
    @Test
    @DisplayName("트랜잭션 없는 공통 사용자 락 호출 거부")
    void 트랜잭션_없는_공통_사용자_락_호출_거부() {
        assertThrows(IllegalTransactionStateException.class,
                () -> userService.lockCurrentSessionUser(user.getId(), sessionId));
    }

    // 호출자의 트랜잭션에서 반환한 사용자 변경의 저장과 무효 세션 거부 검증
    @Test
    @DisplayName("공통 사용자 락의 현재 트랜잭션 참여와 세션 검증")
    void 공통_사용자_락의_현재_트랜잭션_참여와_세션_검증() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            User locked = userService.lockCurrentSessionUser(user.getId(), sessionId);
            assertThat(entityManager.contains(locked)).isTrue();
            locked.changeNickname("공통락검증");
        });
        assertThat(저장된_사용자().getNickname()).isEqualTo("공통락검증");
        assertThrows(BusinessException.class, () -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status ->
                        userService.lockCurrentSessionUser(user.getId(), UUID.randomUUID())));
    }

    // 계정 정보와 기본 외식 금액을 응답하고 다른 계정과 구분하는지 확인
    @Test
    @DisplayName("사용자 ID에 해당하는 내 정보 조회")
    void 사용자_ID에_해당하는_내_정보_조회() {
        assertThat(userService.getMyInfo(user.getId())).isEqualTo(
                new UserResponse(email, "돌멩이1", 12_000));
        assertThat(userService.getMyInfo(otherUser.getId()).email()).isEqualTo(otherEmail);
    }

    // 닉네임과 금액의 실제 저장, 다른 필드와 다른 계정 및 현재 세션 유지 확인
    @Test
    @DisplayName("닉네임과 외식 기준 금액 수정 및 로그인 상태 유지")
    void 닉네임과_외식_기준_금액_수정_및_로그인_상태_유지() {
        userService.updateNickname(user.getId(), sessionId, new UserNicknameUpdateRequest(" 새돌멩이2 "));
        userService.updateDiningOutCost(user.getId(), sessionId,
                new UserDiningOutCostUpdateRequest(new BigDecimal("18000")));

        assertThat(userService.getMyInfo(user.getId())).isEqualTo(
                new UserResponse(email, "새돌멩이2", 18_000));
        assertThat(userService.getMyInfo(otherUser.getId())).isEqualTo(
                new UserResponse(otherEmail, "다른돌멩이", 12_000));
        assertThat(저장된_사용자().getPasswordHash()).isEqualTo(originalPasswordHash);
        assertThat(저장된_사용자().getEmailVerifiedAt()).isEqualTo(user.getEmailVerifiedAt());
        assertThat(현재_세션_존재()).isTrue();
        assertThat(authService.refresh(tokens.refreshToken()).accessToken()).isNotBlank();
    }

    // 새 해시 저장과 세션 삭제, 이전 비밀번호 및 Refresh 거부와 새 비밀번호 로그인 확인
    @Test
    @DisplayName("비밀번호 변경과 기존 세션 종료 및 다른 계정 유지")
    void 비밀번호_변경과_기존_세션_종료_및_다른_계정_유지() {
        userService.changePassword(user.getId(), sessionId, 비밀번호_요청(NEW_PASSWORD));

        String hash = 저장된_사용자().getPasswordHash();
        assertThat(hash).isNotEqualTo(originalPasswordHash).isNotEqualTo(NEW_PASSWORD);
        assertThat(passwordEncoder.matches(NEW_PASSWORD, hash)).isTrue();
        assertThat(현재_세션_존재()).isFalse();
        assertThat(refreshTokenRepository.findByUserId(user.getId())).isEmpty();
        assertThat(userService.getMyInfo(user.getId())).isEqualTo(
                new UserResponse(email, "돌멩이1", 12_000));
        assertThat(userRepository.findById(otherUser.getId())
                .orElseThrow().getPasswordHash()).isEqualTo(originalPasswordHash);
        오류_확인(ErrorCode.AUTH_REFRESH_TOKEN_INVALID, () -> authService.refresh(tokens.refreshToken()));
        오류_확인(ErrorCode.AUTH_LOGIN_FAILED, () -> authService.login(new LoginRequest(email, CURRENT_PASSWORD)));
        assertThat(authService.login(new LoginRequest(email, NEW_PASSWORD)).accessToken()).isNotBlank();
    }

    // 현재 비밀번호 불일치 시 해시와 로그인 세션 유지 확인
    @Test
    @DisplayName("현재 비밀번호 불일치 거부와 기존 상태 유지")
    void 현재_비밀번호_불일치_거부와_기존_상태_유지() {
        오류_확인(ErrorCode.AUTH_CURRENT_PASSWORD_MISMATCH, () -> userService.changePassword(
                user.getId(), sessionId, new UserPasswordChangeRequest("Wrong123!", NEW_PASSWORD)
        ));
        기존_정보와_세션_유지_확인();
    }

    // 현재 비밀번호와 같은 새 비밀번호 거부 및 세션 유지 확인
    @Test
    @DisplayName("현재 비밀번호 재사용 거부와 기존 상태 유지")
    void 현재_비밀번호_재사용_거부와_기존_상태_유지() {
        오류_확인(ErrorCode.AUTH_PASSWORD_SAME_AS_CURRENT,
                () -> userService.changePassword(user.getId(), sessionId, 비밀번호_요청(CURRENT_PASSWORD)));
        기존_정보와_세션_유지_확인();
    }

    // 새 로그인으로 교체된 이전 세션의 세 가지 변경과 탈퇴 모두 거부 확인
    @Test
    @DisplayName("새 로그인으로 교체된 세션의 정보 변경과 탈퇴 거부")
    void 새_로그인으로_교체된_세션의_정보_변경과_탈퇴_거부() {
        authService.login(new LoginRequest(email, CURRENT_PASSWORD));
        모든_변경_거부_확인(sessionId);
        assertThat(refreshTokenRepository.findByUserId(user.getId())
                .orElseThrow().getSessionId()).isNotEqualTo(sessionId);
        assertThat(저장된_사용자().getPasswordHash()).isEqualTo(originalPasswordHash);
    }

    // 만료 시각과 같은 순간부터 닉네임, 금액, 비밀번호 변경과 탈퇴 모두 거부 확인
    @Test
    @DisplayName("세션 만료 시각부터 모든 정보 변경과 탈퇴 거부")
    void 세션_만료_시각부터_모든_정보_변경과_탈퇴_거부() {
        RefreshToken session = refreshTokenRepository.findByUserId(user.getId()).orElseThrow();
        when(clock.instant()).thenReturn(session.getExpiresAt());
        모든_변경_거부_확인(sessionId);
        assertThat(저장된_사용자().getPasswordHash()).isEqualTo(originalPasswordHash);
    }

    // 세션 없는 계정과 다른 세션 식별자의 변경과 탈퇴 거부 확인
    @Test
    @DisplayName("일치하지 않거나 삭제된 세션의 정보 변경과 탈퇴 거부")
    void 일치하지_않거나_삭제된_세션의_정보_변경과_탈퇴_거부() {
        모든_변경_거부_확인(UUID.randomUUID());
        jdbcTemplate.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
        모든_변경_거부_확인(sessionId);
        assertThat(저장된_사용자().getPasswordHash()).isEqualTo(originalPasswordHash);
    }

    // 삭제된 사용자는 조회와 변경, 탈퇴 모두 인증 오류로 처리하는지 확인
    @Test
    @DisplayName("삭제된 계정의 내 정보 조회와 변경 및 탈퇴 거부")
    void 삭제된_계정의_내_정보_조회와_변경_및_탈퇴_거부() {
        jdbcTemplate.update("DELETE FROM users WHERE id = ?", user.getId());
        오류_확인(ErrorCode.AUTH_ACCESS_TOKEN_INVALID, () -> userService.getMyInfo(user.getId()));
        모든_변경_거부_확인(sessionId);
    }

    // 두 요청이 락 조회에 함께 도착한 뒤 각각의 트랜잭션으로 변경, 한 건만 성공 확인
    @Test
    @DisplayName("동시 비밀번호 변경 중 한 건만 성공")
    void 동시_비밀번호_변경_중_한_건만_성공() throws Exception {
        CyclicBarrier ready = new CyclicBarrier(2);
        doAnswer(invocation -> {
            ready.await(5, TimeUnit.SECONDS);
            return 사용자_행_락_원본_조회(invocation);
        }).when(userRepository).findByIdForUpdate(user.getId());
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<ErrorCode> first = executor.submit(this::비밀번호_변경_결과);
            Future<ErrorCode> second = executor.submit(this::비밀번호_변경_결과);
            assertThat(new ErrorCode[]{first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(null, ErrorCode.AUTH_ACCESS_TOKEN_INVALID);
            assertThat(passwordEncoder.matches(NEW_PASSWORD, 저장된_사용자().getPasswordHash())).isTrue();
            assertThat(현재_세션_존재()).isFalse();
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    // 같은 사용자 행 락으로 서로 다른 정보의 동시 변경이 이전 값으로 덮이지 않는지 확인
    @Test
    @DisplayName("동시 닉네임과 금액 수정의 저장값 유지")
    void 동시_닉네임과_금액_수정의_저장값_유지() throws Exception {
        CyclicBarrier ready = new CyclicBarrier(2);
        doAnswer(invocation -> {
            ready.await(5, TimeUnit.SECONDS);
            return 사용자_행_락_원본_조회(invocation);
        }).when(userRepository).findByIdForUpdate(user.getId());
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> nickname = executor.submit(() -> userService.updateNickname(
                    user.getId(), sessionId, new UserNicknameUpdateRequest("새돌멩이2")));
            Future<?> cost = executor.submit(() -> userService.updateDiningOutCost(
                    user.getId(), sessionId, new UserDiningOutCostUpdateRequest(new BigDecimal("18000"))));
            nickname.get(15, TimeUnit.SECONDS);
            cost.get(15, TimeUnit.SECONDS);
            assertThat(userService.getMyInfo(user.getId())).isEqualTo(
                    new UserResponse(email, "새돌멩이2", 18_000));
            assertThat(현재_세션_존재()).isTrue();
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    // 요청이 사용자 행 락을 기다리는 동안 세션이 끝나면 락 획득 후 거부되는지 확인
    @Test
    @DisplayName("사용자 행 락 대기 중 종료된 세션의 변경 거부")
    void 사용자_행_락_대기_중_종료된_세션의_변경_거부() throws Exception {
        CountDownLatch attempted = new CountDownLatch(1);
        doAnswer(invocation -> {
            attempted.countDown();
            return 사용자_행_락_원본_조회(invocation);
        }).when(userRepository).findByIdForUpdate(user.getId());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<ErrorCode> request = new TransactionTemplate(transactionManager).execute(status -> {
                // 별도 트랜잭션이 같은 행을 잠근 상태에서 변경 요청 시작
                userRepository.findByEmailForUpdate(email).orElseThrow();
                Future<ErrorCode> pending = executor.submit(this::비밀번호_변경_결과);
                try {
                    assertThat(attempted.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                jdbcTemplate.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
                return pending;
            });
            assertThat(request.get(15, TimeUnit.SECONDS)).isEqualTo(ErrorCode.AUTH_ACCESS_TOKEN_INVALID);
            assertThat(저장된_사용자().getPasswordHash()).isEqualTo(originalPasswordHash);
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    // 실제 비밀번호 UPDATE와 세션 DELETE 후 오류를 발생시켜 두 변경의 전체 롤백 확인
    @Test
    @DisplayName("비밀번호 변경과 세션 삭제 실패 시 전체 롤백 및 재시도")
    void 비밀번호_변경과_세션_삭제_실패_시_전체_롤백_및_재시도() {
        AtomicBoolean writesApplied = new AtomicBoolean();
        doAnswer(invocation -> {
            entityManager.flush();
            jdbcTemplate.update("DELETE FROM refresh_tokens WHERE user_id = ?", user.getId());
            writesApplied.set(passwordEncoder.matches(NEW_PASSWORD, 저장된_사용자().getPasswordHash())
                    && !현재_세션_존재());
            throw new DataIntegrityViolationException("test session deletion failure");
        }).when(refreshTokenRepository).deleteByUserId(user.getId());

        assertThrows(DataIntegrityViolationException.class,
                () -> userService.changePassword(user.getId(), sessionId, 비밀번호_요청(NEW_PASSWORD)));
        assertThat(writesApplied).isTrue();
        기존_정보와_세션_유지_확인();
        reset(refreshTokenRepository);
        userService.changePassword(user.getId(), sessionId, 비밀번호_요청(NEW_PASSWORD));
        assertThat(passwordEncoder.matches(NEW_PASSWORD, 저장된_사용자().getPasswordHash())).isTrue();
    }

    // 탈퇴 후 사용자를 참조하는 모든 테이블의 행과 해당 이메일의 가입, 재설정 인증 이력 삭제 확인
    @Test
    @DisplayName("탈퇴의 계정과 이용 데이터 및 인증 이력 삭제")
    void 탈퇴의_계정과_이용_데이터_및_인증_이력_삭제() {
        이용_데이터_준비(user, 2);
        인증_이력_준비(email);
        Map<String, Long> before = 사용자_참조_행_수(user.getId());
        assertThat(before).containsKeys(
                "terms_agreements",
                "refresh_tokens",
                "inventory_items",
                "idempotency_keys",
                "meal_plans",
                "meal_plan_usage_counts",
                "cooking_records"
        );
        assertThat(before.values()).allSatisfy(count -> assertThat(count).isPositive());

        userService.withdraw(user.getId(), sessionId);

        assertThat(사용자_참조_행_수(user.getId()).values())
                .allSatisfy(count -> assertThat(count).isZero());
        assertThat(userRepository.existsById(user.getId())).isFalse();
        assertThat(인증_이력_수(email)).isZero();
        오류_확인(ErrorCode.AUTH_REFRESH_TOKEN_INVALID, () -> authService.refresh(tokens.refreshToken()));
        오류_확인(ErrorCode.AUTH_LOGIN_FAILED, () -> authService.login(new LoginRequest(email, CURRENT_PASSWORD)));
    }

    // 한국 자정 경계의 탈퇴일과 본인 조리 기록만 센 완료 횟수 저장 확인
    @ParameterizedTest
    @CsvSource({
            "2026-11-12T14:59:59Z, 2026-11-12",
            "2026-11-12T15:00:00Z, 2026-11-13"
    })
    @DisplayName("탈퇴 통계의 한국 기준 날짜와 조리 완료 횟수")
    void 탈퇴_통계의_한국_기준_날짜와_조리_완료_횟수(Instant withdrawnAt, LocalDate expectedDate) {
        이용_데이터_준비(user, 2);
        이용_데이터_준비(otherUser, 1);
        when(clock.instant()).thenReturn(withdrawnAt);

        userService.withdraw(user.getId(), sessionId);

        assertThat(생성한_탈퇴_통계()).containsExactly(Map.of(
                "withdrawn_on", Date.valueOf(expectedDate),
                "cooking_completed_count", 2
        ));
    }

    // 조리 기록 없는 계정의 0회 통계와 다른 계정의 데이터, 세션 및 인증 이력 유지 확인
    @Test
    @DisplayName("조리 기록 없는 계정의 0회 통계와 다른 계정 유지")
    void 조리_기록_없는_계정의_0회_통계와_다른_계정_유지() {
        이용_데이터_준비(otherUser, 1);
        인증_이력_준비(otherEmail);
        authService.login(new LoginRequest(otherEmail, CURRENT_PASSWORD));
        Map<String, Long> otherBefore = 사용자_참조_행_수(otherUser.getId());

        userService.withdraw(user.getId(), sessionId);

        assertThat(생성한_탈퇴_통계())
                .extracting(row -> row.get("cooking_completed_count"))
                .containsExactly(0);
        assertThat(사용자_참조_행_수(otherUser.getId())).isEqualTo(otherBefore);
        assertThat(refreshTokenRepository.findByUserId(otherUser.getId())).isPresent();
        assertThat(인증_이력_수(otherEmail)).isEqualTo(2);
        assertThat(userService.getMyInfo(otherUser.getId()).email()).isEqualTo(otherEmail);
    }

    // 탈퇴한 이메일의 가입 여부 해제와 같은 이메일의 새 계정 저장 확인
    @Test
    @DisplayName("탈퇴한 이메일의 재가입")
    void 탈퇴한_이메일의_재가입() {
        userService.withdraw(user.getId(), sessionId);

        assertThat(userRepository.existsByEmail(email)).isFalse();
        User rejoined = userRepository.saveAndFlush(
                new User(
                        email,
                        originalPasswordHash,
                        "다시돌멩이",
                        NOW
                )
        );
        assertThat(rejoined.getId()).isNotEqualTo(user.getId());
        assertThat(userService.getMyInfo(rejoined.getId()).email()).isEqualTo(email);
    }

    // 탈퇴가 사용자 행 락을 잡은 동안 대기한 요청이 탈퇴 커밋 후 인증 오류로 거부되는지 확인
    @Test
    @DisplayName("탈퇴 완료 후 락 대기 요청 거부")
    void 탈퇴_완료_후_락_대기_요청_거부() throws Exception {
        CountDownLatch attempted = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<ErrorCode> request = new TransactionTemplate(transactionManager).execute(status -> {
                // 탈퇴가 사용자 행을 잠근 뒤 커밋 전에 같은 사용자의 닉네임 수정 시작
                userService.withdraw(user.getId(), sessionId);
                doAnswer(invocation -> {
                    attempted.countDown();
                    return 사용자_행_락_원본_조회(invocation);
                }).when(userRepository).findByIdForUpdate(user.getId());
                Future<ErrorCode> pending = executor.submit(this::닉네임_변경_결과);
                try {
                    assertThat(attempted.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                return pending;
            });
            assertThat(request.get(15, TimeUnit.SECONDS)).isEqualTo(ErrorCode.AUTH_ACCESS_TOKEN_INVALID);
            assertThat(userRepository.existsById(user.getId())).isFalse();
            assertThat(생성한_탈퇴_통계()).hasSize(1);
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    // 같은 세션의 탈퇴 두 건이 락 조회에 함께 도착해도 한 건만 성공하고 탈퇴 통계가 중복되지 않는지 확인
    @Test
    @DisplayName("동시 탈퇴 중 한 건만 성공과 탈퇴 통계 한 건")
    void 동시_탈퇴_중_한_건만_성공과_탈퇴_통계_한_건() throws Exception {
        CyclicBarrier ready = new CyclicBarrier(2);
        doAnswer(invocation -> {
            ready.await(5, TimeUnit.SECONDS);
            return 사용자_행_락_원본_조회(invocation);
        }).when(userRepository).findByIdForUpdate(user.getId());
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<ErrorCode> first = executor.submit(this::탈퇴_결과);
            Future<ErrorCode> second = executor.submit(this::탈퇴_결과);
            assertThat(new ErrorCode[]{first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(null, ErrorCode.AUTH_ACCESS_TOKEN_INVALID);
            assertThat(userRepository.existsById(user.getId())).isFalse();
            assertThat(생성한_탈퇴_통계()).hasSize(1);
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }
    }

    // 탈퇴 통계 저장과 인증 이력 삭제 후 계정 삭제 오류로 전체 롤백되고 재시도가 성공하는지 확인
    @Test
    @DisplayName("탈퇴 실패 시 전체 롤백과 재시도")
    void 탈퇴_실패_시_전체_롤백과_재시도() {
        인증_이력_준비(email);
        AtomicBoolean writesApplied = new AtomicBoolean();
        doAnswer(invocation -> {
            entityManager.flush();
            writesApplied.set(생성한_탈퇴_통계().size() == 1 && 인증_이력_수(email) == 0);
            throw new DataIntegrityViolationException("test user deletion failure");
        }).when(userRepository).delete(any(User.class));

        assertThrows(DataIntegrityViolationException.class,
                () -> userService.withdraw(user.getId(), sessionId));
        assertThat(writesApplied).isTrue();
        assertThat(생성한_탈퇴_통계()).isEmpty();
        assertThat(인증_이력_수(email)).isEqualTo(2);
        기존_정보와_세션_유지_확인();
        reset(userRepository);
        userService.withdraw(user.getId(), sessionId);
        assertThat(userRepository.existsById(user.getId())).isFalse();
        assertThat(생성한_탈퇴_통계()).hasSize(1);
    }

    // 동시 요청의 대기 시점 조정 후에도 Spring Data 프록시의 실제 행 락 조회 유지
    private Object 사용자_행_락_원본_조회(InvocationOnMock invocation) throws Throwable {
        return mockingDetails(userRepository).getMockCreationSettings().getDefaultAnswer().answer(invocation);
    }

    // 같은 사용자와 세션에 대한 비밀번호 변경 결과의 오류 코드 반환, 성공 시 null
    private ErrorCode 비밀번호_변경_결과() {
        try {
            userService.changePassword(user.getId(), sessionId, 비밀번호_요청(NEW_PASSWORD));
            return null;
        } catch (BusinessException exception) {
            return exception.getErrorCode();
        }
    }

    // 같은 사용자와 세션에 대한 탈퇴 결과의 오류 코드 반환, 성공 시 null
    private ErrorCode 탈퇴_결과() {
        try {
            userService.withdraw(user.getId(), sessionId);
            return null;
        } catch (BusinessException exception) {
            return exception.getErrorCode();
        }
    }

    // 같은 사용자와 세션에 대한 닉네임 변경 결과의 오류 코드 반환, 성공 시 null
    private ErrorCode 닉네임_변경_결과() {
        try {
            userService.updateNickname(user.getId(), sessionId, new UserNicknameUpdateRequest("새돌멩이2"));
            return null;
        } catch (BusinessException exception) {
            return exception.getErrorCode();
        }
    }

    // 현재 비밀번호와 전달한 새 비밀번호로 변경 요청 생성
    private UserPasswordChangeRequest 비밀번호_요청(String newPassword) {
        return new UserPasswordChangeRequest(CURRENT_PASSWORD, newPassword);
    }

    // 세 가지 변경과 탈퇴의 동일한 세션 거부 정책 확인, 거부된 탈퇴는 통계를 남기지 않음
    private void 모든_변경_거부_확인(UUID requestedSessionId) {
        오류_확인(ErrorCode.AUTH_ACCESS_TOKEN_INVALID, () -> userService.updateNickname(
                user.getId(), requestedSessionId, new UserNicknameUpdateRequest("새돌멩이2")));
        오류_확인(ErrorCode.AUTH_ACCESS_TOKEN_INVALID, () -> userService.updateDiningOutCost(
                user.getId(), requestedSessionId, new UserDiningOutCostUpdateRequest(new BigDecimal("18000"))));
        오류_확인(ErrorCode.AUTH_ACCESS_TOKEN_INVALID,
                () -> userService.changePassword(user.getId(), requestedSessionId, 비밀번호_요청(NEW_PASSWORD)));
        오류_확인(ErrorCode.AUTH_ACCESS_TOKEN_INVALID,
                () -> userService.withdraw(user.getId(), requestedSessionId));
        assertThat(생성한_탈퇴_통계()).isEmpty();
    }

    // 약관 동의와 요청 키, 재고와 이용 횟수, 확정 계획 및 요청한 수의 조리 기록을 계정에 저장
    private void 이용_데이터_준비(User owner, int cookingCount) {
        termsAgreementRepository.saveAndFlush(new TermsAgreement(
                owner,
                true,
                "2026-11-01",
                "2026-11-01",
                NOW
        ));
        idempotencyKeyRepository.saveAndFlush(new IdempotencyKey(
                owner,
                IdempotencyOperation.INVENTORY_ITEMS_UPSERT,
                UUID.randomUUID(),
                "0".repeat(64),
                "{}",
                NOW.plusSeconds(3600)
        ));
        inventoryItemRepository.saveAndFlush(new InventoryItem(owner, 재료("소금")));
        mealPlanUsageCountRepository.saveAndFlush(
                new MealPlanUsageCount(owner, WEEK_START, MealPlanUsageScope.TOTAL));
        MealPlan plan = new MealPlan(
                owner,
                WEEK_START,
                false,
                0,
                Set.of(),
                Set.of()
        );
        for (DayOfWeek weekday : List.of(
                DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY, DayOfWeek.FRIDAY
        )) {
            plan.addDay(new MealPlanDay(plan, weekday, MealPlanDayType.ONE, List.of()));
        }
        plan.confirm();
        mealPlanRepository.saveAndFlush(plan);
        for (MealPlanDay day : plan.getDays().subList(0, cookingCount)) {
            cookingRecordRepository.saveAndFlush(new CookingRecord(
                    owner,
                    day,
                    NOW,
                    new BigDecimal("6000"),
                    CostEstimationStatus.COMPLETE,
                    12000,
                    List.of(new CookingRecordMenu("닭고기볶음", false, 0)),
                    List.of(new CookingRecordIngredient(
                            재료("닭고기"),
                            new BigDecimal("150"),
                            new BigDecimal("150"),
                            BigDecimal.ZERO,
                            false
                    ))
            ));
        }
    }

    // 이메일의 가입과 비밀번호 재설정 인증 이력 저장
    private void 인증_이력_준비(String targetEmail) {
        for (VerificationPurpose purpose : VerificationPurpose.values()) {
            emailVerificationRepository.saveAndFlush(new EmailVerification(
                    targetEmail,
                    purpose,
                    "code-hash-" + UUID.randomUUID(),
                    NOW.plusSeconds(300),
                    NOW
            ));
        }
    }

    // 이메일의 인증 이력 수 조회
    private long 인증_이력_수(String targetEmail) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_verifications WHERE email = ?", Long.class, targetEmail);
    }

    // users를 참조하는 모든 FK 테이블에서 사용자 ID에 해당하는 행 수 조회
    // PostgreSQL 카탈로그 기준이라 사용자 FK 테이블이 추가돼도 같은 검증에 포함
    private Map<String, Long> 사용자_참조_행_수(Long userId) {
        List<Map<String, Object>> references = jdbcTemplate.queryForList("""
                SELECT source.relname AS table_name, attribute.attname AS column_name
                FROM pg_constraint constraint_info
                JOIN pg_class source ON source.oid = constraint_info.conrelid
                JOIN pg_attribute attribute ON attribute.attrelid = constraint_info.conrelid
                    AND attribute.attnum = constraint_info.conkey[1]
                WHERE constraint_info.contype = 'f' AND constraint_info.confrelid = 'users'::regclass
                """);
        Map<String, Long> counts = new TreeMap<>();
        for (Map<String, Object> reference : references) {
            String table = (String) reference.get("table_name");
            String column = (String) reference.get("column_name");
            counts.put(table, jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM " + table + " WHERE " + column + " = ?", Long.class, userId));
        }
        return counts;
    }

    // 테스트 시작 후 생성한 탈퇴 통계의 탈퇴일과 조리 완료 횟수 조회
    private List<Map<String, Object>> 생성한_탈퇴_통계() {
        return jdbcTemplate.queryForList("""
                SELECT withdrawn_on, cooking_completed_count FROM user_withdrawal_logs
                WHERE id > ? ORDER BY id
                """, withdrawalLogBaseline);
    }

    // 기존 초기 재료를 이름으로 찾아 식별자 하드코딩 방지
    private Ingredient 재료(String name) {
        return ingredientRepository.findAll().stream()
                .filter(ingredient -> ingredient.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }

    // 사용자 ID로 계정 정보 조회
    private User 저장된_사용자() {
        return userRepository.findById(user.getId()).orElseThrow();
    }

    // 사용자와 세션 식별자 및 현재 시각에 해당하는 활성 세션 확인
    private boolean 현재_세션_존재() {
        return refreshTokenRepository.existsByUserIdAndSessionIdAndExpiresAtAfter(user.getId(), sessionId, NOW);
    }

    // 실패 요청 후 계정 정보와 기존 로그인 세션 유지 확인
    private void 기존_정보와_세션_유지_확인() {
        assertThat(저장된_사용자().getPasswordHash()).isEqualTo(originalPasswordHash);
        assertThat(userService.getMyInfo(user.getId())).isEqualTo(
                new UserResponse(email, "돌멩이1", 12_000));
        assertThat(현재_세션_존재()).isTrue();
        assertThat(refreshTokenRepository.findByUserId(user.getId())
                .orElseThrow().getSessionId()).isEqualTo(sessionId);
    }

    // 서비스 오류 코드 확인
    private void 오류_확인(ErrorCode expected, Runnable action) {
        BusinessException exception = assertThrows(BusinessException.class, action::run);
        assertThat(exception.getErrorCode()).isEqualTo(expected);
    }
}
