package com.dosirock.user.service;

import com.dosirock.auth.repository.EmailVerificationRepository;
import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.cooking.repository.CookingRecordRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.user.domain.User;
import com.dosirock.user.domain.UserWithdrawalLog;
import com.dosirock.user.dto.UserDiningOutCostUpdateRequest;
import com.dosirock.user.dto.UserNicknameUpdateRequest;
import com.dosirock.user.dto.UserPasswordChangeRequest;
import com.dosirock.user.dto.UserResponse;
import com.dosirock.user.repository.UserRepository;
import com.dosirock.user.repository.UserWithdrawalLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

// 사용자 정보 조회와 계정 및 개인 설정 변경, 회원 탈퇴, 사용자 락과 현재 세션 확인
@Service
@RequiredArgsConstructor
public class UserService {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    // 계정 조회와 같은 사용자의 변경을 순서대로 처리할 사용자 행 락, 탈퇴 시 계정 삭제
    private final UserRepository userRepository;
    // 변경 요청의 세션 재확인과 비밀번호 변경 시 로그인 세션 삭제
    private final RefreshTokenRepository refreshTokenRepository;
    // 현재 비밀번호 확인과 새 비밀번호의 BCrypt 해시 생성
    private final PasswordEncoder passwordEncoder;
    // 사용자 행 락 획득 후 세션 만료 판정과 한국 기준 탈퇴일 판정용 Clock
    private final Clock clock;
    // 탈퇴 시점의 전체 조리 완료 횟수 집계
    private final CookingRecordRepository cookingRecordRepository;
    // 사용자 FK가 없어 연쇄 삭제되지 않는 이메일 인증 이력 삭제
    private final EmailVerificationRepository emailVerificationRepository;
    // 개인 식별 정보 없는 탈퇴 통계 저장
    private final UserWithdrawalLogRepository userWithdrawalLogRepository;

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

    // 탈퇴 통계 저장과 이메일 인증 이력 및 계정 삭제의 단일 트랜잭션 처리, 나머지 이용 데이터는 DB 연쇄 삭제
    @Transactional
    public void withdraw(Long userId, UUID sessionId) {
        // 같은 사용자의 변경 요청과 순서를 맞추기 위해 행 락 획득 후 현재 세션 재확인
        User user = lockCurrentSessionUser(userId, sessionId);

        // 계정 삭제 전에 조리 기록 수를 집계해 한국 기준 탈퇴일과 함께 식별 정보 없이 저장
        long cookingCompletedCount = cookingRecordRepository.countByUserId(userId);
        LocalDate withdrawnOn = LocalDate.ofInstant(clock.instant(), KOREA);
        userWithdrawalLogRepository.save(new UserWithdrawalLog(withdrawnOn, cookingCompletedCount));

        // 이메일 인증 이력은 사용자 FK가 없어 연쇄 삭제되지 않으므로 가입, 재설정 목적 모두 직접 삭제
        emailVerificationRepository.deleteByEmail(user.getEmail());

        // 사용자 행 삭제로 약관 동의, 로그인 세션, 냉장고, 요청 키, 계획과 레시피, 이용 횟수, 조리 기록 연쇄 삭제
        userRepository.delete(user);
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
