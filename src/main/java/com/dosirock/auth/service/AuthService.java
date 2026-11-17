package com.dosirock.auth.service;

import com.dosirock.auth.domain.RefreshToken;
import com.dosirock.auth.dto.LoginRequest;
import com.dosirock.auth.dto.TokenResponse;
import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.global.security.CustomUserDetails;
import com.dosirock.global.security.jwt.JwtTokenProvider;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

// 이메일과 비밀번호 로그인, 토큰 발급과 로그인 세션 관리
@Service
@RequiredArgsConstructor
public class AuthService {

    // Refresh 토큰 유효기간: 발급 후 7일
    private static final Duration REFRESH_TOKEN_EXPIRATION = Duration.ofDays(7);
    // Refresh 토큰 원문 생성에 사용할 난수: 32바이트
    private static final int REFRESH_TOKEN_BYTE_LENGTH = 32;
    // Refresh 토큰 생성에 사용하는 Java 표준 보안용 난수 생성기
    private static final SecureRandom RANDOM = new SecureRandom();

    // 이메일과 비밀번호의 로그인 인증 요청
    private final AuthenticationManager authenticationManager;
    // 로그인 세션 변경 전 사용자 행 락 획득
    private final UserRepository userRepository;
    // 현재 Refresh 토큰과 로그인 세션 저장 및 삭제
    private final RefreshTokenRepository refreshTokenRepository;
    // 사용자와 세션 식별자를 포함한 Access JWT 발급
    private final JwtTokenProvider jwtTokenProvider;
    // Refresh 토큰 발급과 세션 만료 시각 계산용 Clock
    private final Clock clock;

    // 이메일과 비밀번호 인증 후 새 로그인 세션 생성 및 Access 토큰과 Refresh 토큰 발급
    @Transactional
    public TokenResponse login(LoginRequest request) {
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(new UsernamePasswordAuthenticationToken(
                    request.email(), request.password()
            ));
        } catch (BadCredentialsException e) {
            // 미가입과 비밀번호 불일치만 통일하고 DB 장애 등 시스템 오류는 그대로 전달
            throw new BusinessException(ErrorCode.AUTH_LOGIN_FAILED);
        }

        CustomUserDetails principal = (CustomUserDetails) authentication.getPrincipal();
        // 비밀번호 인증을 마친 후 사용자 행 락 획득
        User user = userRepository.findByIdForUpdate(principal.getUserId())
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_LOGIN_FAILED));

        Instant now = clock.instant();
        UUID sessionId = UUID.randomUUID();
        String refreshToken = generateRefreshToken();
        String tokenHash = hashRefreshToken(refreshToken);

        refreshTokenRepository.deleteByUserId(user.getId());
        // 새 행의 INSERT보다 기존 행의 DELETE를 먼저 반영하여 사용자별 UNIQUE 충돌 방지
        refreshTokenRepository.flush();
        refreshTokenRepository.save(new RefreshToken(
                user, tokenHash, sessionId, now.plus(REFRESH_TOKEN_EXPIRATION)
        ));

        String accessToken = jwtTokenProvider.createAccessToken(user.getId(), sessionId);
        return new TokenResponse(accessToken, refreshToken);
    }

    // 현재 Refresh 토큰 확인 후 같은 세션의 Access 토큰과 Refresh 토큰 재발급
    @Transactional
    public TokenResponse refresh(String rawRefreshToken) {
        String tokenHash = hashRefreshToken(rawRefreshToken);
        // 락 대기 전에는 사용자 ID만 조회
        // 토큰을 먼저 읽으면 락 획득 후 재조회해도 이전 값이 그대로 반환되어 토큰이 바뀌었는지 알 수 없음
        Long userId = refreshTokenRepository.findUserIdByTokenHash(tokenHash)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_REFRESH_TOKEN_INVALID));

        // 로그인, 재발급과 로그아웃의 같은 사용자 토큰 변경을 순서대로 처리할 행 락 획득
        userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_REFRESH_TOKEN_INVALID));
        RefreshToken current = refreshTokenRepository.findByUserId(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_REFRESH_TOKEN_INVALID));

        // 락 대기 중 교체 또는 만료된 토큰 거부, 기존 유효 세션은 삭제하지 않음
        Instant now = clock.instant();
        if (!tokenHash.equals(current.getTokenHash()) || !now.isBefore(current.getExpiresAt())) {
            throw new BusinessException(ErrorCode.AUTH_REFRESH_TOKEN_INVALID);
        }

        String refreshToken = generateRefreshToken();
        current.rotate(hashRefreshToken(refreshToken), now.plus(REFRESH_TOKEN_EXPIRATION));
        // 관리 중인 엔티티 변경을 UPDATE로 반영, 실패 시 기존 해시와 만료 시각 함께 롤백
        refreshTokenRepository.flush();

        String accessToken = jwtTokenProvider.createAccessToken(userId, current.getSessionId());
        return new TokenResponse(accessToken, refreshToken);
    }

    // 사용자 행 락 안에서 요청한 로그인 세션만 삭제
    @Transactional
    public void logout(Long userId, UUID sessionId) {
        if (userRepository.findByIdForUpdate(userId).isEmpty()) {
            return;
        }

        // 이미 교체되거나 삭제된 세션은 새 세션에 영향을 주지 않고 종료
        refreshTokenRepository.deleteByUserIdAndSessionId(userId, sessionId);
    }

    // 32바이트 난수를 패딩 없는 Base64URL로 변환한 43자 Refresh 토큰 생성
    private String generateRefreshToken() {
        byte[] randomBytes = new byte[REFRESH_TOKEN_BYTE_LENGTH];
        RANDOM.nextBytes(randomBytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
    }

    // Refresh 토큰 원문을 DB 저장용 SHA-256 해시로 변환
    private String hashRefreshToken(String rawToken) {
        try {
            byte[] hashBytes = MessageDigest.getInstance("SHA-256")
                    .digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashBytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Refresh 토큰 해시 계산 실패", e);
        }
    }
}
