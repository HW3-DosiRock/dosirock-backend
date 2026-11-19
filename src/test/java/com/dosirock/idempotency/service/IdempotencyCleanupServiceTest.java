package com.dosirock.idempotency.service;

import com.dosirock.idempotency.domain.IdempotencyKey;
import com.dosirock.idempotency.domain.IdempotencyOperation;
import com.dosirock.idempotency.repository.IdempotencyKeyRepository;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

// 실제 PostgreSQL에서 보관 만료 기록의 정리와 유효한 성공 응답 및 계정 유지 검증
@SpringBootTest
@Transactional
class IdempotencyCleanupServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-19T02:00:00Z");
    private static final String BODY = "{\"success\":true,\"data\":null,\"error\":null}";

    @Autowired
    private IdempotencyCleanupService cleanupService;
    @Autowired
    private IdempotencyKeyRepository idempotencyKeyRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 정리 기준 시각과 만료 경계 고정
    @MockitoBean
    private Clock clock;

    // 정리 작업의 기준 시각 준비
    @BeforeEach
    void 정리_기준_시각_준비() {
        when(clock.instant()).thenReturn(NOW);
    }

    // 만료 직전과 같은 시각의 기록 삭제, 유효한 본문과 연결 계정 유지 및 반복 정리 확인
    @Test
    @DisplayName("요청 기록 만료 경계의 삭제와 유효 응답 및 계정 유지")
    void 요청_기록_만료_경계의_삭제와_유효_응답_및_계정_유지() {
        User user = userRepository.save(new User(
                "idempotency-cleanup-" + UUID.randomUUID() + "@example.com",
                "test-password-hash",
                "돌멩이1",
                NOW
        ));
        IdempotencyKey expired = 기록_저장(user, NOW.minusNanos(1_000));
        IdempotencyKey boundary = 기록_저장(user, NOW);
        IdempotencyKey valid = 기록_저장(user, NOW.plusNanos(1_000));

        cleanupService.deleteExpiredKeys();
        cleanupService.deleteExpiredKeys();

        assertThat(기록_수(expired.getId())).isZero();
        assertThat(기록_수(boundary.getId())).isZero();
        assertThat(기록_수(valid.getId())).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT response_body FROM idempotency_keys WHERE id = ?", String.class, valid.getId()
        )).isEqualTo(BODY);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE id = ?", Integer.class, user.getId()
        )).isEqualTo(1);
    }

    // 같은 사용자의 독립된 요청 키와 지정한 만료 시각 저장
    private IdempotencyKey 기록_저장(User user, Instant expiresAt) {
        return idempotencyKeyRepository.saveAndFlush(new IdempotencyKey(
                user,
                IdempotencyOperation.INVENTORY_ITEMS_UPSERT,
                UUID.randomUUID(),
                "a".repeat(64),
                BODY,
                expiresAt
        ));
    }

    // 정리 후 영속성 컨텍스트의 엔티티 대신 실제 DB의 기록 수 조회
    private int 기록_수(Long id) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM idempotency_keys WHERE id = ?", Integer.class, id);
    }
}
