package com.dosirock.auth.exception;

import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;

// 인증 코드 불일치 시 실패 횟수를 저장하고 오류를 반환하기 위한 예외
public class VerificationCodeMismatchException extends BusinessException {

    // 생성자: 인증 코드 불일치에 해당하는 공통 오류 지정
    public VerificationCodeMismatchException() {
        super(ErrorCode.AUTH_VERIFICATION_CODE_MISMATCH);
    }
}
