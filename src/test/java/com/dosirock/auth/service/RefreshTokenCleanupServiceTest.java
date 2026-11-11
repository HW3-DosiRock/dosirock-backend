package com.dosirock.auth.service;

import com.dosirock.auth.domain.RefreshToken;
import com.dosirock.auth.repository.RefreshTokenRepository;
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
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

// 실제 PostgreSQL에서 만료 세션 삭제와 유효한 세션 및 계정 유지 검증
@SpringBootTest
@Transactional
class RefreshTokenCleanupServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-11T08:00:00Z");

    @Autowired
    private RefreshTokenCleanupService cleanupService;
    @Autowired
    private RefreshTokenRepository refreshTokenRepository;
    @Autowired
    private UserRepository userRepository;

    // 영속성 컨텍스트의 기존 엔티티 대신 실제 DB의 삭제 결과 조회
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 정리 시각과 만료 경계를 고정하는 Clock
    @MockitoBean
    private Clock clock;

    // 테스트 데이터와 삭제 결과를 함께 롤백할 정리 기준 시각 준비
    @BeforeEach
    void 정리_기준_시각_준비() {
        when(clock.instant()).thenReturn(NOW);
    }

    // DB의 마이크로초 정밀도로 만료 전, 같은 시각, 만료 후의 삭제 여부와 계정 유지 확인
    @Test
    @DisplayName("세션 만료 경계의 삭제와 유효한 세션 및 계정 유지")
    void 세션_만료_경계의_삭제와_유효한_세션_및_계정_유지() {
        RefreshToken expired = 세션_저장(NOW.minusNanos(1_000));
        RefreshToken atBoundary = 세션_저장(NOW);
        RefreshToken valid = 세션_저장(NOW.plusNanos(1_000));

        cleanupService.deleteExpiredTokens();

        assertThat(세션_행_수(expired.getId())).isZero();
        assertThat(세션_행_수(atBoundary.getId())).isZero();
        assertThat(세션_행_수(valid.getId())).isEqualTo(1);
        for (RefreshToken token : List.of(expired, atBoundary, valid)) {
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM users WHERE id = ?", Integer.class, token.getUser().getId()
            )).isEqualTo(1);
        }
    }

    // 최초 만료 시각이 지난 뒤에도 재발급으로 연장된 세션과 현재 해시 및 식별자 유지 확인
    @Test
    @DisplayName("재발급으로 만료 시각이 연장된 로그인 세션 유지")
    void 재발급으로_만료_시각이_연장된_로그인_세션_유지() {
        RefreshToken token = 세션_저장(NOW.plusSeconds(30));
        String renewedHash = "f".repeat(64);
        token.rotate(renewedHash, NOW.plusSeconds(7 * 24 * 60 * 60));
        refreshTokenRepository.flush();
        when(clock.instant()).thenReturn(NOW.plusSeconds(60));

        cleanupService.deleteExpiredTokens();

        assertThat(세션_행_수(token.getId())).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM refresh_tokens WHERE id = ? AND token_hash = ? AND session_id = ?",
                Integer.class, token.getId(), renewedHash, token.getSessionId()
        )).isEqualTo(1);
    }

    // 사용자별 한 행 제약을 지키는 독립된 계정과 지정한 만료 시각의 세션 저장
    private RefreshToken 세션_저장(Instant expiresAt) {
        String email = "cleanup-" + UUID.randomUUID() + "@example.com";
        User user = userRepository.save(new User(email, "test-password-hash", "돌멩이1", NOW));
        String tokenHash = UUID.randomUUID().toString().replace("-", "").repeat(2);
        return refreshTokenRepository.saveAndFlush(new RefreshToken(
                user, tokenHash, UUID.randomUUID(), expiresAt
        ));
    }

    // 일괄 DELETE 후 JPA 캐시를 거치지 않는 실제 세션 행 수 조회
    private int 세션_행_수(Long tokenId) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM refresh_tokens WHERE id = ?", Integer.class, tokenId
        );
    }
}
