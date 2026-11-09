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
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// User 엔티티의 PostgreSQL 저장과 이메일 제약 검증
@SpringBootTest
@Transactional // 테스트 메서드가 끝나면 DB 변경 내용을 롤백
class UserRepositoryTest {

    @Autowired // Spring이 필요한 객체를 자동으로 주입해주는 어노테이션
    private UserRepository userRepository;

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
