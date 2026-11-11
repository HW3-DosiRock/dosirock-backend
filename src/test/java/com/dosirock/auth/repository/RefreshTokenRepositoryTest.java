package com.dosirock.auth.repository;

import com.dosirock.auth.domain.RefreshToken;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// Refresh 토큰과 로그인 세션의 PostgreSQL 저장, 중복 제약과 연쇄 삭제 검증
@SpringBootTest
@Transactional // 테스트 메서드 종료 시 DB 변경 내용 롤백
class RefreshTokenRepositoryTest {

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 사용자 ID로 저장된 토큰 해시, 세션 식별자와 만료 시각 조회
    @Test
    @DisplayName("Refresh 토큰과 로그인 세션 정보 저장 및 조회")
    void 토큰과_로그인_세션_정보_저장_및_조회() {
        User user = userRepository.saveAndFlush(테스트_사용자());
        String tokenHash = "a".repeat(64);
        UUID sessionId = UUID.randomUUID();
        Instant expiresAt = Instant.parse("2026-11-18T00:00:00Z");
        assertThat(refreshTokenRepository.findByUserId(user.getId())).isEmpty();

        RefreshToken savedToken = refreshTokenRepository.saveAndFlush(
                new RefreshToken(
                        user,
                        tokenHash,
                        sessionId,
                        expiresAt
                )
        );

        // 영속성 컨텍스트의 저장 객체 대신 DB에서 읽은 매핑 결과 확인
        entityManager.clear();
        RefreshToken foundToken = refreshTokenRepository.findByUserId(user.getId()).orElseThrow();

        assertThat(foundToken.getId()).isNotNull().isEqualTo(savedToken.getId());
        assertThat(foundToken.getUser().getId()).isEqualTo(user.getId());
        assertThat(foundToken.getTokenHash()).isEqualTo(tokenHash);
        assertThat(foundToken.getSessionId()).isEqualTo(sessionId);
        assertThat(foundToken.getExpiresAt()).isEqualTo(expiresAt);
    }

    // 같은 사용자 계정에 두 번째 토큰 저장 시 사용자별 UNIQUE 제약 위반 확인
    @Test
    @DisplayName("같은 사용자의 중복 Refresh 토큰 저장 거부")
    void 같은_사용자의_중복_토큰_저장_거부() {
        User user = userRepository.saveAndFlush(테스트_사용자());
        refreshTokenRepository.saveAndFlush(테스트_토큰(user, "a".repeat(64)));

        // flush 시점의 DB 제약 위반 확인, 예외 발생 후 같은 트랜잭션의 DB 조회 제외
        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> refreshTokenRepository.saveAndFlush(테스트_토큰(user, "b".repeat(64)))
        );
        assertThat(exception.getMostSpecificCause().getMessage()).contains("uq_refresh_tokens_user");
    }

    // 다른 사용자 계정에 같은 해시 저장 시 token_hash의 UNIQUE 제약 위반 확인
    @Test
    @DisplayName("서로 다른 사용자의 중복 토큰 해시 저장 거부")
    void 서로_다른_사용자의_중복_토큰_해시_저장_거부() {
        User firstUser = userRepository.saveAndFlush(테스트_사용자());
        User secondUser = userRepository.saveAndFlush(테스트_사용자());
        String tokenHash = "a".repeat(64);
        refreshTokenRepository.saveAndFlush(테스트_토큰(firstUser, tokenHash));

        DataIntegrityViolationException exception = assertThrows(
                DataIntegrityViolationException.class,
                () -> refreshTokenRepository.saveAndFlush(테스트_토큰(secondUser, tokenHash))
        );
        assertThat(exception.getMostSpecificCause().getMessage()).contains("uq_refresh_tokens_token_hash");
    }

    // 사용자 행 삭제 시 DB의 ON DELETE CASCADE를 통한 토큰과 세션 행 삭제 확인
    @Test
    @DisplayName("사용자 삭제 시 Refresh 토큰과 로그인 세션의 연쇄 삭제")
    void 사용자_삭제_시_토큰과_로그인_세션의_연쇄_삭제() {
        User user = userRepository.saveAndFlush(테스트_사용자());
        RefreshToken token = refreshTokenRepository.saveAndFlush(테스트_토큰(user, "a".repeat(64)));

        // JPA의 삭제 전파 대신 사용자 행만 직접 삭제하여 DB 외래키 동작 검증
        assertThat(jdbcTemplate.update("DELETE FROM users WHERE id = ?", user.getId())).isEqualTo(1);
        entityManager.clear();

        assertThat(refreshTokenRepository.findById(token.getId())).isEmpty();
        assertThat(refreshTokenRepository.findByUserId(user.getId())).isEmpty();
    }

    // Repository 검증용 사용자 생성
    private User 테스트_사용자() {
        return new User(
                "refresh-repository-" + UUID.randomUUID() + "@example.com",
                "encoded-password",
                "테스트사용자",
                Instant.parse("2026-11-11T00:00:00Z")
        );
    }

    // 해시 생성과 토큰 유효성 판단을 제외한 Repository 검증용 저장 데이터 생성
    private RefreshToken 테스트_토큰(User user, String tokenHash) {
        return new RefreshToken(
                user,
                tokenHash,
                UUID.randomUUID(),
                Instant.parse("2026-11-18T00:00:00Z")
        );
    }
}
