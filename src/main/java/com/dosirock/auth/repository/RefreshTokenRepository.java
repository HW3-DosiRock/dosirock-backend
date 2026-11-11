package com.dosirock.auth.repository;

import com.dosirock.auth.domain.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

// 사용자별 현재 Refresh 토큰과 로그인 세션을 관리하는 Repository
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    // 사용자 ID를 기준으로 현재 저장된 Refresh 토큰과 세션 조회
    Optional<RefreshToken> findByUserId(Long userId);
}
