package com.dosirock.user.repository;

import com.dosirock.global.util.EmailNormalizer;
import com.dosirock.user.domain.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// User 엔티티의 PostgreSQL 저장과 이메일, 외식 기준 금액 및 재고 변경 횟수 제약 검증
@SpringBootTest
@Transactional // 테스트 메서드가 끝나면 DB 변경 내용을 롤백
class UserRepositoryTest {

    @Autowired // Spring이 필요한 객체를 자동으로 주입해주는 어노테이션
    private UserRepository userRepository;

    // Entity의 초기값과 별개로 DB 기본값 및 제약을 확인하기 위한 SQL 실행
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 정규화한 이메일로 저장 전과 저장 후의 가입 여부 확인
    @Test
    @DisplayName("정규화한 이메일의 가입 여부 조회")
    void 정규화한_이메일의_가입_여부_조회() {
        String email = EmailNormalizer.normalize(" Repository-" + UUID.randomUUID() + "@EXAMPLE.COM ");
        assertFalse(userRepository.existsByEmail(email));

        // save(): Entity를 저장하도록 등록
        // flush(): 그 내용을 즉시 DB에 반영
        User user = userRepository.saveAndFlush(테스트_사용자(email));

        assertTrue(userRepository.existsByEmail(email));
        assertNotNull(user.getCreatedAt()); // 생성 시각이 자동 기록되었는지 확인
        assertNotNull(user.getUpdatedAt()); // 수정 시각이 자동 기록되었는지 확인
    }

    // 대문자 또는 앞뒤 공백이 있는 이메일의 CHECK 제약 위반 확인
    @ParameterizedTest
    @ValueSource(strings = {"Repository-", " repository-"})
    @DisplayName("정규화되지 않은 이메일 저장 거부")
    void 정규화되지_않은_이메일_저장_거부(String prefix) {
        User user = 테스트_사용자(prefix + UUID.randomUUID() + "@example.com");

        // assertThrows: 지정한 예외가 발생하는지 검증
        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> userRepository.saveAndFlush(user)
        );
        assertTrue(exception.getMostSpecificCause().getMessage().contains("chk_users_email_normalized"));
    }

    // 이미 사용 중인 이메일의 UNIQUE 제약 위반 확인
    @Test
    @DisplayName("중복 이메일 저장 거부")
    void 중복_이메일_저장_거부() {
        String email = "repository-" + UUID.randomUUID() + "@example.com";
        userRepository.saveAndFlush(테스트_사용자(email));

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> userRepository.saveAndFlush(테스트_사용자(email))
        );
        assertTrue(exception.getMostSpecificCause().getMessage().contains("uq_users_email"));
    }

    // 기존 회원가입 생성 방식으로 만든 계정의 외식 기준 금액 기본값 저장 확인
    @Test
    @DisplayName("신규 계정의 외식 기준 금액 기본값 저장")
    void 신규_계정의_외식_기준_금액_기본값_저장() {
        User user = 테스트_사용자("repository-" + UUID.randomUUID() + "@example.com");
        assertEquals(12_000, user.getDiningOutCost());

        User saved = userRepository.saveAndFlush(user);

        Integer diningOutCost = jdbcTemplate.queryForObject(
                "SELECT dining_out_cost FROM users WHERE id = ?",
                Integer.class,
                saved.getId()
        );
        assertEquals(12_000, diningOutCost);
    }

    // 외식 기준 금액을 생략한 SQL 저장에도 DB 기본값 적용 확인
    @Test
    @DisplayName("외식 기준 금액 생략 시 DB 기본값 적용")
    void 외식_기준_금액_생략_시_DB_기본값_적용() {
        Long userId = jdbcTemplate.queryForObject("""
                INSERT INTO users (email, password_hash, nickname, email_verified_at)
                VALUES (?, 'encoded-password', '테스트사용자', CURRENT_TIMESTAMP)
                RETURNING id
                """, Long.class, "repository-" + UUID.randomUUID() + "@example.com");

        User saved = userRepository.findById(userId).orElseThrow();

        assertEquals(12_000, saved.getDiningOutCost());
    }

    // 허용 범위 양 끝 금액의 DB 저장과 Entity 조회 확인
    @ParameterizedTest
    @ValueSource(ints = {1_000, 100_000})
    @DisplayName("외식 기준 금액 범위 양 끝값 저장과 조회")
    void 외식_기준_금액_범위_양끝값_저장과_조회(int diningOutCost) {
        Long userId = 외식_기준_금액을_지정한_사용자_저장(diningOutCost);

        User saved = userRepository.findById(userId).orElseThrow();

        assertEquals(diningOutCost, saved.getDiningOutCost());
    }

    // 애플리케이션을 거치지 않은 저장도 범위 밖 금액의 DB CHECK 제약 위반 확인
    @ParameterizedTest
    @ValueSource(ints = {999, 100_001})
    @DisplayName("범위 밖 외식 기준 금액 저장 거부")
    void 범위_밖_외식_기준_금액_저장_거부(int diningOutCost) {
        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> 외식_기준_금액을_지정한_사용자_저장(diningOutCost)
        );

        assertTrue(exception.getMostSpecificCause().getMessage().contains("chk_users_dining_out_cost_range"));
    }

    // 외식 기준 금액의 명시적인 null 저장에 대한 DB NOT NULL 제약 위반 확인
    @Test
    @DisplayName("외식 기준 금액 null 저장 거부")
    void 외식_기준_금액_null_저장_거부() {
        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> 외식_기준_금액을_지정한_사용자_저장(null)
        );

        assertTrue(exception.getMostSpecificCause().getMessage().contains("dining_out_cost"));
    }

    // 기존 회원가입 생성 방식의 신규 계정에 재고 변경 버전 0 저장 검증
    @Test
    @DisplayName("신규 계정의 재고 변경 횟수 기본값 저장")
    void 신규_계정의_재고_변경_횟수_기본값_저장() {
        User user = 테스트_사용자("repository-" + UUID.randomUUID() + "@example.com");
        assertEquals(0L, user.getInventoryVersion());

        User saved = userRepository.saveAndFlush(user);

        Long inventoryVersion = jdbcTemplate.queryForObject(
                "SELECT inventory_version FROM users WHERE id = ?",
                Long.class,
                saved.getId()
        );
        assertEquals(0L, inventoryVersion);
    }

    // 재고 변경 버전 증가 결과의 DB 저장 검증
    @Test
    @DisplayName("재고 변경 횟수 증가 후 저장")
    void 재고_변경_횟수_증가_후_저장() {
        User saved = userRepository.saveAndFlush(테스트_사용자("repository-" + UUID.randomUUID() + "@example.com"));

        saved.increaseInventoryVersion();
        saved.increaseInventoryVersion();
        userRepository.flush();

        Long inventoryVersion = jdbcTemplate.queryForObject(
                "SELECT inventory_version FROM users WHERE id = ?",
                Long.class,
                saved.getId()
        );
        assertEquals(2L, inventoryVersion);
    }

    // 재고 변경 버전 음수 직접 입력의 DB CHECK 제약 위반 검증
    @Test
    @DisplayName("음수 재고 변경 횟수 저장 거부")
    void 음수_재고_변경_횟수_저장_거부() {
        User saved = userRepository.saveAndFlush(테스트_사용자("repository-" + UUID.randomUUID() + "@example.com"));

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("UPDATE users SET inventory_version = -1 WHERE id = ?", saved.getId())
        );

        assertTrue(exception.getMostSpecificCause().getMessage()
                .contains("chk_users_inventory_version_non_negative"));
    }

    // DB 제약 검증을 위한 외식 기준 금액 직접 지정과 저장 행 ID 반환
    private Long 외식_기준_금액을_지정한_사용자_저장(Integer diningOutCost) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO users (email, password_hash, nickname, email_verified_at, dining_out_cost)
                VALUES (?, 'encoded-password', '테스트사용자', CURRENT_TIMESTAMP, ?)
                RETURNING id
                """, Long.class, "repository-" + UUID.randomUUID() + "@example.com", diningOutCost);
    }

    // Repository 저장 검증용 사용자 생성
    private User 테스트_사용자(String email) {
        return new User(
                email,
                "encoded-password",
                "테스트사용자",
                Instant.parse("2026-11-06T00:00:00Z")
        );
    }
}
