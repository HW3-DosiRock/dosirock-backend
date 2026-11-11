package com.dosirock.auth.repository;

import com.dosirock.auth.domain.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

// 사용자별 현재 Refresh 토큰과 로그인 세션을 관리하는 Repository
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    // 락 획득 전 토큰 해시로 사용자 ID만 조회, 현재 토큰은 락 안에서 별도 조회
    @Query("SELECT r.user.id FROM RefreshToken r WHERE r.tokenHash = :tokenHash")
    Optional<Long> findUserIdByTokenHash(@Param("tokenHash") String tokenHash);

    // 사용자 ID를 기준으로 현재 저장된 Refresh 토큰과 세션 조회
    Optional<RefreshToken> findByUserId(Long userId);

    // 요청의 사용자와 세션 식별자가 일치하고 만료 시각 전인 현재 세션 존재 여부
    boolean existsByUserIdAndSessionIdAndExpiresAtAfter(Long userId, UUID sessionId, Instant now);

    // 새 로그인 시 교체할 사용자의 기존 토큰과 세션 삭제
    void deleteByUserId(Long userId);

    // 요청한 세션만 삭제하여 이전 로그아웃 요청의 새 로그인 세션 삭제 방지
    void deleteByUserIdAndSessionId(Long userId, UUID sessionId);

    // 만료 시각이 현재 시각과 같거나 이전인 토큰과 세션 정보 일괄 삭제
    @Modifying
    @Query("DELETE FROM RefreshToken token WHERE token.expiresAt <= :now")
    void deleteExpiredTokens(@Param("now") Instant now);
}
