package com.dosirock.global.response;

import com.dosirock.global.exception.ErrorResponse;
import com.fasterxml.jackson.annotation.JsonInclude;

// API 응답 공통 형식
// success로 요청 성공 여부를 표시하고, 처리 결과는 data에, 오류 정보는 error에 담는 구조

// null 필드도 JSON 응답에 포함
// Jackson 기본 설정에서도 포함되지만, 전역 설정 변경에 대비해 명시
@JsonInclude(JsonInclude.Include.ALWAYS)

// success: 요청 성공 여부
// data: 성공 시 반환할 데이터
// error: 실패 시 반환할 오류 정보
public record CommonResponse<T>(boolean success, T data, ErrorResponse error) {

    // 성공 응답 (data 포함)
    // 요청 처리 결과를 data에 담은 성공 응답 생성
    public static <T> CommonResponse<T> success(T data) {
        return new CommonResponse<>(true, data, null);
    }

    // 성공 응답 (data 없음)
    // success(T data): 직접 작성한 메서드. 매개변수가 있어 충돌 X
    // success(): record의 boolean success 필드로 인해 자동 생성되는 메서드
    // 따라서 이름 충돌을 방지하기 위해 success() 대신 noData() 사용
    public static CommonResponse<Void> noData() {
        return new CommonResponse<>(true, null, null);
    }

    // 실패 응답 (당연히! data 없음)
    // 오류 정보를 error에 담고 data를 비운 실패 응답 생성
    public static CommonResponse<Void> failure(ErrorResponse error) {
        return new CommonResponse<>(false, null, error);
    }
}
