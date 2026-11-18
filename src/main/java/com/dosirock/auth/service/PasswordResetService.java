package com.dosirock.auth.service;

import com.dosirock.auth.domain.VerificationPurpose;
import com.dosirock.auth.dto.PasswordResetRequest;
import com.dosirock.auth.exception.VerificationCodeMismatchException;
import com.dosirock.auth.repository.EmailVerificationRepository;
import com.dosirock.auth.repository.RefreshTokenRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.user.domain.User;
import com.dosirock.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// 이메일 인증을 완료한 사용자의 비밀번호 변경과 재설정 인증 이력 및 로그인 세션 삭제
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    // 비밀번호 재설정 전 사용자 행 락 획득
    private final UserRepository userRepository;
    // 재설정 완료 후 해당 목적의 인증 이력 삭제
    private final EmailVerificationRepository emailVerificationRepository;
    // 재설정 완료 후 기존 로그인 세션 삭제
    private final RefreshTokenRepository refreshTokenRepository;

    // EmailVerificationService의 최신 재설정 코드, 최초 만료 시각과 확인 완료 여부 검증 재사용
    private final EmailVerificationService emailVerificationService;

    // 현재 비밀번호 비교와 새 비밀번호의 BCrypt 해시 계산
    private final PasswordEncoder passwordEncoder;

    // 비밀번호 변경과 재설정 이력 및 세션 삭제의 단일 트랜잭션 처리
    // 코드 불일치는 실패 횟수 저장을 위해 롤백 제외, 다른 처리 실패는 전체 롤백
    @Transactional(noRollbackFor = VerificationCodeMismatchException.class)
    public void resetPassword(PasswordResetRequest request) {
        String email = request.email();

        // 사용자 조회부터 쓰기 락 적용, 같은 계정의 로그인과 재설정 등 변경 작업 대기
        User user = userRepository.findByEmailForUpdate(email)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_VERIFICATION_NOT_FOUND));

        // 비밀번호 변경 전에 코드 검증 완료, 불일치 시 실패 횟수만 변경된 상태로 종료
        emailVerificationService.validatePasswordResetAuthorization(email, request.code());

        // 인증 이력 삭제 전에 현재 비밀번호 재사용 거부, 다른 비밀번호로 재시도 가능
        if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.AUTH_PASSWORD_SAME_AS_CURRENT);
        }

        // 비밀번호 원문 대신 새 BCrypt 해시 반영
        String newPasswordHash = passwordEncoder.encode(request.newPassword());
        user.changePasswordHash(newPasswordHash);

        // 변경 성공 시 해당 이메일의 PASSWORD_RESET 이력 전체 삭제
        emailVerificationRepository.deleteByEmailAndPurpose(email, VerificationPurpose.PASSWORD_RESET);
        // 현재 세션 삭제로 기존 Access 토큰과 Refresh 토큰 사용 차단
        refreshTokenRepository.deleteByUserId(user.getId());
    }
}
