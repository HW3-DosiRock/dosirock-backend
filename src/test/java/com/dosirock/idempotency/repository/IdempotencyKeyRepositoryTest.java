package com.dosirock.idempotency.repository;

import com.dosirock.idempotency.domain.IdempotencyKey;
import com.dosirock.idempotency.domain.IdempotencyOperation;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 PostgreSQL의 요청 기록 저장과 조회, 필수값과 조합 제약 및 만료 삭제 검증
@SpringBootTest
@Transactional
class IdempotencyKeyRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-11-19T02:00:00Z");
    private static final IdempotencyOperation OPERATION = IdempotencyOperation.INVENTORY_ITEMS_UPSERT;
    private static final String HASH = "a".repeat(64);
    private static final String BODY = "{\"success\":true,\"data\":null,\"error\":null}";

    @Autowired
    private IdempotencyKeyRepository idempotencyKeyRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 작업 구분과 UUID, 해시 및 긴 JSON 본문의 실제 저장값 복원 확인
    @Test
    @DisplayName("요청 처리 기록의 저장과 조회 및 응답 본문 유지")
    void 요청_처리_기록의_저장과_조회_및_응답_본문_유지() {
        User user = 사용자();
        UUID key = UUID.randomUUID();
        String body = "{\"message\":\"" + "응답 본문 ".repeat(200) + "\"}";
        IdempotencyKey saved = idempotencyKeyRepository.saveAndFlush(new IdempotencyKey(
                user,
                OPERATION,
                key,
                HASH,
                body,
                NOW
        ));
        entityManager.clear();

        IdempotencyKey found = idempotencyKeyRepository.findByUserIdAndOperationAndIdempotencyKey(
                user.getId(),
                OPERATION,
                key
        ).orElseThrow();

        assertThat(found.getId()).isEqualTo(saved.getId());
        assertThat(found.getUser().getId()).isEqualTo(user.getId());
        assertThat(found.getOperation()).isEqualTo(OPERATION);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT operation FROM idempotency_keys WHERE id = ?", String.class, saved.getId()
        )).isEqualTo("INVENTORY_ITEMS_UPSERT");
        assertThat(found.getIdempotencyKey()).isEqualTo(key);
        assertThat(found.getRequestHash()).isEqualTo(HASH);
        assertThat(found.getResponseBody()).isEqualTo(body);
        assertThat(found.getExpiresAt()).isEqualTo(NOW);
    }

    // 동일 사용자와 작업 및 요청 키의 성공 기록 중복 저장 거부 확인
    @Test
    @DisplayName("동일 사용자와 작업 및 요청 키의 중복 저장 거부")
    void 동일_사용자와_작업_및_요청_키의_중복_저장_거부() {
        User user = 사용자();
        UUID key = UUID.randomUUID();
        idempotencyKeyRepository.saveAndFlush(기록(user, key, NOW));

        assertThrows(DataIntegrityViolationException.class,
                () -> idempotencyKeyRepository.saveAndFlush(기록(user, key, NOW.plusSeconds(1))));
    }

    // 같은 키의 사용자별 구분과 같은 사용자의 다른 키 저장 및 미등록 키 부재 확인
    @Test
    @DisplayName("사용자와 요청 키별 기록 구분 및 기록 부재")
    void 사용자와_요청_키별_기록_구분_및_기록_부재() {
        User user = 사용자();
        User otherUser = 사용자();
        UUID key = UUID.randomUUID();
        UUID otherKey = UUID.randomUUID();
        IdempotencyKey first = idempotencyKeyRepository.saveAndFlush(기록(user, key, NOW));
        IdempotencyKey second = idempotencyKeyRepository.saveAndFlush(기록(otherUser, key, NOW));
        IdempotencyKey third = idempotencyKeyRepository.saveAndFlush(기록(user, otherKey, NOW));
        entityManager.clear();

        assertThat(idempotencyKeyRepository.findByUserIdAndOperationAndIdempotencyKey(user.getId(), OPERATION, key))
                .map(IdempotencyKey::getId).contains(first.getId());
        assertThat(idempotencyKeyRepository.findByUserIdAndOperationAndIdempotencyKey(otherUser.getId(), OPERATION, key))
                .map(IdempotencyKey::getId).contains(second.getId());
        assertThat(idempotencyKeyRepository.findByUserIdAndOperationAndIdempotencyKey(user.getId(), OPERATION, otherKey))
                .map(IdempotencyKey::getId).contains(third.getId());
        assertThat(idempotencyKeyRepository.findByUserIdAndOperationAndIdempotencyKey(
                user.getId(), OPERATION, UUID.randomUUID()
        )).isEmpty();
    }

    // 요청 처리 기록의 필수 연결 정보와 만료 시각 누락 거부 확인
    @Test
    @DisplayName("요청 처리 기록의 필수 식별 정보와 만료 시각 누락 거부")
    void 요청_처리_기록의_필수_식별_정보와_만료_시각_누락_거부() {
        User user = 사용자();
        UUID key = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class,
                () -> new IdempotencyKey(
                        null,
                        OPERATION,
                        key,
                        HASH,
                        BODY,
                        NOW
                ));
        assertThrows(IllegalArgumentException.class,
                () -> new IdempotencyKey(
                        user,
                        null,
                        key,
                        HASH,
                        BODY,
                        NOW
                ));
        assertThrows(IllegalArgumentException.class,
                () -> new IdempotencyKey(
                        user,
                        OPERATION,
                        null,
                        HASH,
                        BODY,
                        NOW
                ));
        assertThrows(IllegalArgumentException.class,
                () -> new IdempotencyKey(
                        user,
                        OPERATION,
                        key,
                        HASH,
                        BODY,
                        null
                ));
    }

    // Service가 전달할 SHA-256 소문자 16진수 해시의 길이와 형식 검증
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "abc", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
            "gggggggggggggggggggggggggggggggggggggggggggggggggggggggggggggggg"})
    @DisplayName("요청 해시 누락과 길이 및 소문자 16진수 형식 위반 거부")
    void 요청_해시_누락과_길이_및_소문자_16진수_형식_위반_거부(String hash) {
        assertThrows(IllegalArgumentException.class,
                () -> new IdempotencyKey(
                        사용자(),
                        OPERATION,
                        UUID.randomUUID(),
                        hash,
                        BODY,
                        NOW
                ));
    }

    // 성공 응답 본문이 없는 처리 기록 생성 거부 확인
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\n"})
    @DisplayName("성공 응답 본문의 누락과 빈 값 거부")
    void 성공_응답_본문의_누락과_빈_값_거부(String body) {
        assertThrows(IllegalArgumentException.class,
                () -> new IdempotencyKey(
                        사용자(),
                        OPERATION,
                        UUID.randomUUID(),
                        HASH,
                        body,
                        NOW
                ));
    }

    // 애플리케이션 생성자 밖의 저장에도 사용자 필수값과 참조 무결성 적용 확인
    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {Long.MAX_VALUE})
    @DisplayName("사용자 누락과 존재하지 않는 사용자 참조의 DB 저장 거부")
    void 사용자_누락과_존재하지_않는_사용자_참조의_DB_저장_거부(Long userId) {
        assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update("""
                INSERT INTO idempotency_keys
                    (user_id, operation, idempotency_key, request_hash, response_body, expires_at)
                VALUES (?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
                """,
                userId,
                OPERATION.name(),
                UUID.randomUUID(),
                HASH,
                BODY
        ));
    }

    // 계정 삭제에 따른 요청 키와 성공 응답의 연쇄 삭제 확인
    @Test
    @DisplayName("사용자 삭제 시 요청 처리 기록의 연쇄 삭제")
    void 사용자_삭제_시_요청_처리_기록의_연쇄_삭제() {
        User user = 사용자();
        IdempotencyKey saved = idempotencyKeyRepository.saveAndFlush(기록(user, UUID.randomUUID(), NOW));
        entityManager.clear();

        jdbcTemplate.update("DELETE FROM users WHERE id = ?", user.getId());

        assertThat(기록_수(saved.getId())).isZero();
    }

    // 지정한 만료 기록만 삭제하고 같은 시각의 다른 기록과 유효 기록 유지 확인
    @Test
    @DisplayName("특정 만료 기록의 조건부 삭제와 다른 기록 유지")
    void 특정_만료_기록의_조건부_삭제와_다른_기록_유지() {
        User user = 사용자();
        IdempotencyKey expired = idempotencyKeyRepository.saveAndFlush(기록(user, UUID.randomUUID(), NOW));
        IdempotencyKey other = idempotencyKeyRepository.saveAndFlush(기록(user, UUID.randomUUID(), NOW));
        IdempotencyKey valid = idempotencyKeyRepository.saveAndFlush(기록(user, UUID.randomUUID(), NOW.plusNanos(1_000)));

        idempotencyKeyRepository.deleteExpiredKey(expired.getId(), NOW);
        idempotencyKeyRepository.deleteExpiredKey(valid.getId(), NOW);
        idempotencyKeyRepository.deleteExpiredKey(expired.getId(), NOW);

        assertThat(기록_수(expired.getId())).isZero();
        assertThat(기록_수(other.getId())).isEqualTo(1);
        assertThat(기록_수(valid.getId())).isEqualTo(1);
        assertThat(entityManager.contains(user)).isTrue();
    }

    // DB의 마이크로초 정밀도를 기준으로 만료 시각 이하만 삭제하는 쿼리 검증
    @Test
    @DisplayName("만료 기록 일괄 삭제의 현재 시각 경계")
    void 만료_기록_일괄_삭제의_현재_시각_경계() {
        User user = 사용자();
        IdempotencyKey expired = idempotencyKeyRepository.saveAndFlush(기록(user, UUID.randomUUID(), NOW.minusNanos(1_000)));
        IdempotencyKey boundary = idempotencyKeyRepository.saveAndFlush(기록(user, UUID.randomUUID(), NOW));
        IdempotencyKey valid = idempotencyKeyRepository.saveAndFlush(기록(user, UUID.randomUUID(), NOW.plusNanos(1_000)));

        idempotencyKeyRepository.deleteExpiredKeys(NOW);

        assertThat(기록_수(expired.getId())).isZero();
        assertThat(기록_수(boundary.getId())).isZero();
        assertThat(기록_수(valid.getId())).isEqualTo(1);
    }

    // 중복 가입 제약과 겹치지 않는 테스트 계정 저장
    private User 사용자() {
        return userRepository.save(new User(
                "idempotency-repository-" + UUID.randomUUID() + "@example.com",
                "test-password-hash",
                "돌멩이1",
                NOW
        ));
    }

    // 지정한 사용자와 키 및 만료 시각의 성공 기록 생성
    private IdempotencyKey 기록(User user, UUID key, Instant expiresAt) {
        return new IdempotencyKey(
                user,
                OPERATION,
                key,
                HASH,
                BODY,
                expiresAt
        );
    }

    // 일괄 DELETE 후 JPA 캐시를 거치지 않는 실제 기록 수 조회
    private int 기록_수(Long id) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM idempotency_keys WHERE id = ?", Integer.class, id);
    }
}
