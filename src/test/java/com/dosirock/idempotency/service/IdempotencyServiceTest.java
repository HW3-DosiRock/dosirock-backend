package com.dosirock.idempotency.service;

import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.idempotency.domain.IdempotencyKey;
import com.dosirock.idempotency.domain.IdempotencyOperation;
import com.dosirock.idempotency.repository.IdempotencyKeyRepository;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

// 실제 트랜잭션의 이전 성공 응답 반환과 만료 키 재사용 및 호출자 롤백 검증
@SpringBootTest
class IdempotencyServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-19T02:00:00Z");
    private static final Instant EXPIRES_AT = NOW.plus(Duration.ofDays(7));
    private static final IdempotencyOperation OPERATION = IdempotencyOperation.INVENTORY_ITEMS_UPSERT;
    private static final String HASH = "a".repeat(64);
    private static final String OTHER_HASH = "b".repeat(64);
    private static final String BODY = "{\"success\":true,\"data\":{\"message\":\"첫 응답\"},\"error\":null}";
    private static final String OTHER_BODY = "{\"success\":true,\"data\":{\"message\":\"새 응답\"},\"error\":null}";

    @Autowired
    private IdempotencyService idempotencyService;
    @Autowired
    private IdempotencyKeyRepository idempotencyKeyRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private EntityManager entityManager;

    // 업무용 보관 기간과 만료 경계 고정
    @MockitoBean
    private Clock clock;

    private User user;
    private TransactionTemplate transaction;

    // 테스트 자체의 트랜잭션 없이 호출자 트랜잭션과 롤백을 확인할 계정 준비
    @BeforeEach
    void 테스트_계정과_기준_시각_준비() {
        when(clock.instant()).thenReturn(NOW);
        transaction = new TransactionTemplate(transactionManager);
        user = userRepository.save(new User(
                "idempotency-service-" + UUID.randomUUID() + "@example.com",
                "test-password-hash",
                "돌멩이1",
                NOW
        ));
    }

    // 커밋된 테스트 계정과 연결된 요청 처리 기록 정리
    @AfterEach
    void 테스트_계정과_요청_기록_정리() {
        userRepository.deleteById(user.getId());
    }

    // 조회와 저장 모두 호출자 트랜잭션 없이 실행되지 않는지 확인
    @Test
    @DisplayName("트랜잭션 없는 요청 기록 조회와 저장 거부")
    void 트랜잭션_없는_요청_기록_조회와_저장_거부() {
        UUID key = UUID.randomUUID();

        assertThrows(IllegalTransactionStateException.class,
                () -> idempotencyService.findResponse(user.getId(), OPERATION, key, HASH));
        assertThrows(IllegalTransactionStateException.class,
                () -> idempotencyService.saveResponse(user, OPERATION, key, HASH, BODY));
        assertThat(기록_수()).isZero();
    }

    // 저장된 요청 키가 없는 경우 새 업무 처리를 위한 빈 결과 확인
    @Test
    @DisplayName("처리 기록이 없는 요청의 빈 응답")
    void 처리_기록이_없는_요청의_빈_응답() {
        Optional<String> result = transaction.execute(status -> {
            사용자_락_조회();
            return idempotencyService.findResponse(user.getId(), OPERATION, UUID.randomUUID(), HASH);
        });

        assertThat(result).isEmpty();
        assertThat(기록_수()).isZero();
    }

    // 이전 성공 응답의 정확한 반환과 7일 보관 및 최초 만료 시각 유지 확인
    @Test
    @DisplayName("동일 요청의 이전 성공 응답 반환과 최초 만료 시각 유지")
    void 동일_요청의_이전_성공_응답_반환과_최초_만료_시각_유지() {
        UUID key = UUID.randomUUID();
        응답_저장(key, HASH, BODY);
        assertThat(저장된_기록(key).getExpiresAt()).isEqualTo(EXPIRES_AT);
        when(clock.instant()).thenReturn(EXPIRES_AT.minusNanos(1_000));

        Optional<String> result = transaction.execute(status -> {
            사용자_락_조회();
            return idempotencyService.findResponse(user.getId(), OPERATION, key, HASH);
        });

        assertThat(result).contains(BODY);
        assertThat(기록_수()).isEqualTo(1);
        assertThat(저장된_기록(key).getExpiresAt()).isEqualTo(EXPIRES_AT);
    }

    // 유효한 동일 키의 다른 요청 내용을 거부하고 최초 성공 기록 유지 확인
    @Test
    @DisplayName("유효한 동일 요청 키의 다른 내용 거부와 최초 기록 유지")
    void 유효한_동일_요청_키의_다른_내용_거부와_최초_기록_유지() {
        UUID key = UUID.randomUUID();
        응답_저장(key, HASH, BODY);

        BusinessException exception = assertThrows(BusinessException.class, () ->
                transaction.execute(status -> {
                    사용자_락_조회();
                    return idempotencyService.findResponse(user.getId(), OPERATION, key, OTHER_HASH);
        }));

        assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_CONFLICT);
        assertThat(저장된_기록(key).getRequestHash()).isEqualTo(HASH);
        assertThat(저장된_기록(key).getResponseBody()).isEqualTo(BODY);
        assertThat(기록_수()).isEqualTo(1);
    }

    // 정기 정리 없이 만료 시각에 다른 내용으로 같은 키 저장 및 새 성공 응답 반환 확인
    @Test
    @DisplayName("만료 경계의 동일 키 재사용과 새 성공 응답 반환")
    void 만료_경계의_동일_키_재사용과_새_성공_응답_반환() {
        UUID key = UUID.randomUUID();
        응답_저장(key, HASH, BODY);
        Long previousId = 저장된_기록(key).getId();
        when(clock.instant()).thenReturn(EXPIRES_AT);

        transaction.executeWithoutResult(status -> {
            User locked = 사용자_락_조회();
            assertThat(idempotencyService.findResponse(user.getId(), OPERATION, key, OTHER_HASH)).isEmpty();
            assertThat(entityManager.contains(locked)).isTrue();
            locked.increaseInventoryVersion();
            idempotencyService.saveResponse(locked, OPERATION, key, OTHER_HASH, OTHER_BODY);
            idempotencyKeyRepository.flush();
        });

        IdempotencyKey replacement = 저장된_기록(key);
        assertThat(replacement.getId()).isNotEqualTo(previousId);
        assertThat(replacement.getRequestHash()).isEqualTo(OTHER_HASH);
        assertThat(replacement.getExpiresAt()).isEqualTo(EXPIRES_AT.plus(Duration.ofDays(7)));
        assertThat(기록_수()).isEqualTo(1);
        assertThat(userRepository.findById(user.getId()).orElseThrow().getInventoryVersion()).isEqualTo(1);
        Optional<String> replay = transaction.execute(status -> {
            사용자_락_조회();
            return idempotencyService.findResponse(user.getId(), OPERATION, key, OTHER_HASH);
        });
        assertThat(replay).contains(OTHER_BODY);
    }

    // 만료 시각을 지난 기록도 내용 비교 없이 삭제하여 새 요청으로 처리하는지 확인
    @Test
    @DisplayName("만료 시각 이후 요청 기록의 삭제와 빈 응답")
    void 만료_시각_이후_요청_기록의_삭제와_빈_응답() {
        UUID key = UUID.randomUUID();
        응답_저장(key, HASH, BODY);
        when(clock.instant()).thenReturn(EXPIRES_AT.plusNanos(1_000));

        Optional<String> result = transaction.execute(status -> {
            사용자_락_조회();
            return idempotencyService.findResponse(user.getId(), OPERATION, key, OTHER_HASH);
        });

        assertThat(result).isEmpty();
        assertThat(기록_수()).isZero();
    }

    // DB에 반영한 사용자 변경과 성공 기록이 호출자 예외로 함께 롤백되는지 확인
    @Test
    @DisplayName("호출자 실패 시 성공 기록과 사용자 변경 롤백 및 같은 키 재시도")
    void 호출자_실패_시_성공_기록과_사용자_변경_롤백_및_같은_키_재시도() {
        UUID key = UUID.randomUUID();

        assertThrows(IllegalStateException.class, () ->
                transaction.executeWithoutResult(status -> {
                    User locked = 사용자_락_조회();
                    locked.increaseInventoryVersion();
                    idempotencyService.saveResponse(locked, OPERATION, key, HASH, BODY);
                    idempotencyKeyRepository.flush();
                    assertThat(기록_수()).isEqualTo(1);
                    assertThat(jdbcTemplate.queryForObject(
                            "SELECT inventory_version FROM users WHERE id = ?", Long.class, user.getId()
                    )).isEqualTo(1);

                    throw new IllegalStateException("호출자 실패 검증");
                })
        );

        assertThat(기록_수()).isZero();
        assertThat(userRepository.findById(user.getId()).orElseThrow().getInventoryVersion()).isZero();
        응답_저장(key, HASH, BODY);
        assertThat(저장된_기록(key).getResponseBody()).isEqualTo(BODY);
    }

    // 만료 기록 교체 후 실패하면 최초 기록과 사용자 변경도 함께 복구되는지 확인
    @Test
    @DisplayName("만료 기록 교체 실패 시 원래 기록 복구와 같은 키 재시도")
    void 만료_기록_교체_실패_시_원래_기록_복구와_같은_키_재시도() {
        UUID key = UUID.randomUUID();
        응답_저장(key, HASH, BODY);
        Long previousId = 저장된_기록(key).getId();
        when(clock.instant()).thenReturn(EXPIRES_AT);

        assertThrows(IllegalStateException.class, () ->
                transaction.executeWithoutResult(status -> {
                    User locked = 사용자_락_조회();
                    assertThat(idempotencyService.findResponse(user.getId(), OPERATION, key, OTHER_HASH)).isEmpty();
                    locked.increaseInventoryVersion();
                    idempotencyService.saveResponse(locked, OPERATION, key, OTHER_HASH, OTHER_BODY);
                    idempotencyKeyRepository.flush();
                    assertThat(jdbcTemplate.queryForObject(
                            "SELECT request_hash FROM idempotency_keys WHERE user_id = ?", String.class, user.getId()
                    )).isEqualTo(OTHER_HASH);

                    throw new IllegalStateException("만료 기록 교체 실패 검증");
                })
        );

        assertThat(저장된_기록(key).getId()).isEqualTo(previousId);
        assertThat(저장된_기록(key).getResponseBody()).isEqualTo(BODY);
        assertThat(저장된_기록(key).getExpiresAt()).isEqualTo(EXPIRES_AT);
        assertThat(userRepository.findById(user.getId()).orElseThrow().getInventoryVersion()).isZero();
        transaction.executeWithoutResult(status -> {
            User locked = 사용자_락_조회();
            assertThat(idempotencyService.findResponse(user.getId(), OPERATION, key, OTHER_HASH)).isEmpty();
            idempotencyService.saveResponse(locked, OPERATION, key, OTHER_HASH, OTHER_BODY);
        });
        assertThat(기록_수()).isEqualTo(1);
        assertThat(저장된_기록(key).getResponseBody()).isEqualTo(OTHER_BODY);
    }

    // 실제 Service와 같은 사용자 행 락 획득
    private User 사용자_락_조회() {
        return userRepository.findByIdForUpdate(user.getId()).orElseThrow();
    }

    // 사용자 락을 유지하는 호출자 트랜잭션에서 성공 응답 저장
    private void 응답_저장(UUID key, String hash, String body) {
        transaction.executeWithoutResult(status ->
                idempotencyService.saveResponse(
                        사용자_락_조회(),
                        OPERATION,
                        key,
                        hash,
                        body
                )
        );
    }

    // 커밋된 요청 키의 현재 저장값 조회
    private IdempotencyKey 저장된_기록(UUID key) {
        return idempotencyKeyRepository.findByUserIdAndOperationAndIdempotencyKey(user.getId(), OPERATION, key)
                .orElseThrow();
    }

    // 현재 트랜잭션의 실제 DB 요청 기록 수 조회
    private int 기록_수() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM idempotency_keys WHERE user_id = ?", Integer.class, user.getId()
        );
    }
}
