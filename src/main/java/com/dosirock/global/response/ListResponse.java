package com.dosirock.global.response;

import java.util.List;

// 목록 항목과 전체 건수를 담는 응답 형식을 통일 (재료 목록, 레시피 목록, 장보기 목록 등에 사용)
public record ListResponse<T>(List<T> items, int totalCount) {

    // 전달된 항목 수를 전체 건수로 사용하는 목록 응답 생성
    public static <T> ListResponse<T> of(List<T> items) {
        return new ListResponse<>(items, items.size());
    }
}
