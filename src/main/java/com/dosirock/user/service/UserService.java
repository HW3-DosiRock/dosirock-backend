package com.dosirock.user.service;

import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.user.domain.User;
import com.dosirock.user.dto.UserDiningOutCostUpdateRequest;
import com.dosirock.user.dto.UserNicknameUpdateRequest;
import com.dosirock.user.dto.UserPasswordChangeRequest;
import com.dosirock.user.dto.UserResponse;
import com.dosirock.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.UUID;

// 사용자 정보 조회와 계정 및 개인 설정 변경, 사용자 락과 현재 세션 확인
@Service
@RequiredArgsConstructor
public class UserService {

    // 계정 조회와 같은 사용자의 변경을 순서대로 처리할 사용자 행 락
    private final UserRepository userRepository;
    // 변경 요청의 세션 재확인과 비밀번호 변경 시 로그인 세션 삭제
    private final RefreshTokenRepository refreshTokenRepository;
    // 현재 비밀번호 확인과 새 비밀번호의 BCrypt 해시 생성
    private final PasswordEncoder passwordEncoder;
    // 사용자 행 락 획득 후 세션 만료 판정용 Clock
    private final Clock clock;

    // 인증 정보의 사용자 ID에 해당하는 내 정보 조회
    @Transactional(readOnly = true)
    public UserResponse getMyInfo(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_ACCESS_TOKEN_INVALID));
        return UserResponse.from(user);
    }

    // 현재 세션 확인 후 닉네임 변경, 로그인 상태 유지
    @Transactional
    public void updateNickname(Long userId, UUID sessionId, UserNicknameUpdateRequest request) {
        User user = lockCurrentSessionUser(userId, sessionId);
        user.changeNickname(request.nickname());
    }

    // 현재 세션 확인 후 외식 기준 금액 변경, 로그인 상태 유지
    @Transactional
    public void updateDiningOutCost(Long userId, UUID sessionId, UserDiningOutCostUpdateRequest request) {
        User user = lockCurrentSessionUser(userId, sessionId);
        // intValueExact: 정수로 정확히 변환할 수 없는 금액은 예외 발생
        user.changeDiningOutCost(request.diningOutCost().intValueExact());
    }

    // 현재 비밀번호 확인과 새 BCrypt 해시 저장 및 로그인 세션 삭제의 단일 트랜잭션 처리
    @Transactional
    public void changePassword(Long userId, UUID sessionId, UserPasswordChangeRequest request) {
        User user = lockCurrentSessionUser(userId, sessionId);

        // matches: 입력한 비밀번호 원문과 저장된 BCrypt 해시의 일치 여부 확인
        if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.AUTH_CURRENT_PASSWORD_MISMATCH);
        }

        // 새 비밀번호도 기존 해시와 비교하여 현재 비밀번호 재사용 거부
        if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.AUTH_PASSWORD_SAME_AS_CURRENT);
        }

        // 새 비밀번호의 BCrypt 해시 반영, 별도 save() 없이 JPA 변경 감지로 DB 저장
        user.changePasswordHash(passwordEncoder.encode(request.newPassword()));
        // 세션 삭제가 커밋되면 기존 Access 토큰과 Refresh 토큰의 이후 요청 거부
        refreshTokenRepository.deleteByUserId(userId);
    }

    // 호출한 변경 작업의 트랜잭션에서 사용자 행 락 획득과 현재 세션 재확인
    @Transactional(propagation = Propagation.MANDATORY)
    public User lockCurrentSessionUser(Long userId, UUID sessionId) {
        // 같은 사용자의 변경 작업(로그인, 재발급, 로그아웃 등) 간 충돌을 막기 위한 사용자 행 쓰기 락 획득
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_ACCESS_TOKEN_INVALID));

        // 필터 인증 후 락 대기 중 세션이 종료되거나 교체될 수 있으므로 락 획득 뒤 재확인
        // 요청한 사용자와 세션 식별자가 일치하고 만료 시각 전인 세션만 허용
        if (!refreshTokenRepository.existsByUserIdAndSessionIdAndExpiresAtAfter(userId, sessionId, clock.instant())) {
            throw new BusinessException(ErrorCode.AUTH_ACCESS_TOKEN_INVALID);
        }
        return user;
    }
}
