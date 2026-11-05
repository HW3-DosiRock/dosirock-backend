package com.dosirock.global.exception;

// 서비스에서 예상한 오류 상황이 발생했을 때, 오류 코드와 안내 메시지를 전달하기 위한 예외
public class BusinessException extends RuntimeException {

    // 발생한 오류의 ErrorCode 저장
    private final ErrorCode errorCode;
    // 오류에 대한 추가 정보 저장
    private final Object details;

    // 생성자: errorCode의 기본 안내 문구를 message로 사용하고, details는 null로 설정
    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.getMessage(), null);
    }

    // 생성자: errorCode, message, details를 전달받아 예외 생성
    public BusinessException(ErrorCode errorCode, String message, Object details) {
        super(message);
        this.errorCode = errorCode;
        this.details = details;
    }

    // getter: HTTP 상태와 오류 응답에 사용할 ErrorCode 조회
    public ErrorCode getErrorCode() {
        return errorCode;
    }

    // getter: 오류 응답에 포함할 추가 정보 조회
    public Object getDetails() {
        return details;
    }
}