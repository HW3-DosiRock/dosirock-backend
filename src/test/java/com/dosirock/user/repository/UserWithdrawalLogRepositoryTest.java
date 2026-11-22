package com.dosirock.user.repository;

import com.dosirock.user.domain.UserWithdrawalLog;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 실제 PostgreSQL의 탈퇴 통계 저장과 조회, 개인 식별 컬럼 부재 및 DB 제약 검증
@SpringBootTest
@Transactional // 테스트에서 만든 탈퇴 통계만 롤백하고 기존 데이터 유지
class UserWithdrawalLogRepositoryTest {

    // 탈퇴 통계의 기준이 되는 한국 날짜
    private static final LocalDate WITHDRAWN_ON = LocalDate.of(2026, 11, 22);

    @Autowired
    private UserWithdrawalLogRepository userWithdrawalLogRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 영속성 컨텍스트를 비운 뒤에도 탈퇴일과 조리 완료 횟수가 유지되는지 검증
    @ParameterizedTest
    @ValueSource(longs = {0, 37})
    @DisplayName("탈퇴 통계의 저장과 조회")
    void 탈퇴_통계의_저장과_조회(long count) {
        UserWithdrawalLog saved = userWithdrawalLogRepository.saveAndFlush(
                new UserWithdrawalLog(WITHDRAWN_ON, count));
        entityManager.clear();

        UserWithdrawalLog found = userWithdrawalLogRepository.findById(saved.getId()).orElseThrow();

        assertThat(found.getWithdrawnOn()).isEqualTo(WITHDRAWN_ON);
        assertThat(found.getCookingCompletedCount()).isEqualTo(count);
    }

    // 생성자의 탈퇴일 누락과 음수 및 INTEGER 범위 초과 횟수 거부 검증
    @Test
    @DisplayName("탈퇴 통계 생성의 필수값과 횟수 범위 검증")
    void 탈퇴_통계_생성의_필수값과_횟수_범위_검증() {
        assertThrows(IllegalArgumentException.class, () -> new UserWithdrawalLog(null, 0));
        assertThrows(IllegalArgumentException.class, () -> new UserWithdrawalLog(WITHDRAWN_ON, -1));
        assertThrows(ArithmeticException.class,
                () -> new UserWithdrawalLog(WITHDRAWN_ON, (long) Integer.MAX_VALUE + 1));
    }

    // SQL 직접 입력의 음수 조리 완료 횟수 거부 검증
    @Test
    @DisplayName("음수 조리 완료 횟수의 저장 거부")
    void 음수_조리_완료_횟수의_저장_거부() {
        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(
                        "INSERT INTO user_withdrawal_logs (withdrawn_on, cooking_completed_count) VALUES (?, -1)",
                        WITHDRAWN_ON)
        );

        assertThat(exception.getMostSpecificCause().getMessage())
                .contains("chk_user_withdrawal_logs_count");
    }

    // SQL 직접 입력의 탈퇴일과 조리 완료 횟수 누락 거부 검증
    @ParameterizedTest
    @ValueSource(strings = {
            "INSERT INTO user_withdrawal_logs (withdrawn_on, cooking_completed_count) VALUES (NULL, 0)",
            "INSERT INTO user_withdrawal_logs (withdrawn_on, cooking_completed_count) VALUES ('2026-11-22', NULL)"
    })
    @DisplayName("탈퇴 통계의 필수값 누락 저장 거부")
    void 탈퇴_통계의_필수값_누락_저장_거부(String sql) {
        assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(sql));
    }

    // 사용자 FK와 이메일, 시각 컬럼 없이 식별자와 탈퇴일 및 횟수만 존재하는지 검증
    @Test
    @DisplayName("탈퇴 통계 테이블의 개인 식별 컬럼 부재")
    void 탈퇴_통계_테이블의_개인_식별_컬럼_부재() {
        List<String> columns = jdbcTemplate.queryForList("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema = current_schema() AND table_name = 'user_withdrawal_logs'
                ORDER BY ordinal_position
                """, String.class);
        Integer foreignKeys = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.table_constraints
                WHERE table_schema = current_schema() AND table_name = 'user_withdrawal_logs'
                  AND constraint_type = 'FOREIGN KEY'
                """, Integer.class);

        assertThat(columns).containsExactly("id", "withdrawn_on", "cooking_completed_count");
        assertThat(foreignKeys).isZero();
    }
}
