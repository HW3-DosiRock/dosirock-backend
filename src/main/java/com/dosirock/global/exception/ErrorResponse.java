package com.dosirock.global.exception;

import com.fasterxml.jackson.annotation.JsonInclude;

// API 에러 응답 공통 형식
// 공통 실패 응답의 error에 포함할 오류 코드, 안내 문구와 상세 정보

// details가 null이어도 JSON 응답에 포함
// Jackson 기본 설정에서도 포함되지만, 전역 설정 변경에 대비해 명시
@JsonInclude(JsonInclude.Include.ALWAYS)

// code: 클라이언트가 오류를 구분할 때 사용하는 ErrorCode 상수 이름
// message: 사용자에게 표시할 오류 안내 문구
// details: 필드별 검증 오류 등 추가 정보, 미제공 시 null
public record ErrorResponse(String code, String message, Object details) {

    // 오류 응답 (기본 message, details는 null)
    // 기본 안내 문구를 사용하고 상세 정보를 비운 오류 응답 생성
    public static ErrorResponse of(ErrorCode errorCode) {
        return of(errorCode, errorCode.getMessage(), null);
    }

    // 오류 응답 (message와 details 지정)
    // 지정한 안내 문구와 입력별 오류 등 상세 정보를 담은 오류 응답 생성
    public static ErrorResponse of(ErrorCode errorCode, String message, Object details) {
        return new ErrorResponse(errorCode.name(), message, details);
    }
}
