package com.dosirock.global.exception;

import org.springframework.http.HttpStatus;

// 공통 API 오류별 HTTP 상태와 기본 안내 문구를 정의한 Enum
public enum ErrorCode {

    // 요청 값의 검증 조건 위반
    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "요청 값이 올바르지 않습니다."),

    // 잘못된 JSON 또는 요청 값의 형식 변환 실패
    REQUEST_INVALID_FORMAT(HttpStatus.BAD_REQUEST, "요청 형식이 올바르지 않습니다."),

    // 요청 경로와 일치하는 API 또는 리소스 없음
    ENDPOINT_NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 주소를 찾을 수 없습니다."),

    // 요청 경로에서 허용하지 않는 HTTP 메서드
    REQUEST_METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 요청 메서드입니다."),

    // 서버에서 지원하지 않는 요청 본문의 미디어 타입
    REQUEST_MEDIA_TYPE_NOT_SUPPORTED(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "지원하지 않는 요청 미디어 타입입니다."),

    // 반환값 검증 실패 또는 예상하지 못한 서버 오류
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다.");

    // 각 항목의 HTTP 상태 저장
    private final HttpStatus status;
    // 	각 항목의 기본 안내 문구 저장
    private final String message;

    // 생성자: 오류별 HTTP 상태와 기본 안내 문구 초기화(저장)
    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    // getter: 오류 응답에 사용할 HTTP 상태 조회
    public HttpStatus getStatus() {
        return status;
    }

    // getter: 사용자에게 표시할 기본 안내 문구 조회
    public String getMessage() {
        return message;
    }
}
