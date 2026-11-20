package com.dosirock.global.response;

import com.dosirock.global.exception.ErrorCode;
import com.dosirock.global.exception.ErrorResponse;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// 성공과 실패 및 목록 공통 응답의 JSON 직렬화 형식과 필드 유지 검증
class CommonResponseTest {

    // 전역 null 제외 설정에서도 공통 응답의 null 필드 유지 여부 검증
    private final JsonMapper mapper = JsonMapper.builder()
            .changeDefaultPropertyInclusion(inclusion ->
                    inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
            .build();

    // 1. 데이터가 있는 성공 응답: success=true, data 포함, error=null
    @Test
    @DisplayName("성공 응답의 데이터와 error null 유지")
    void 성공_응답의_데이터와_오류_null_유지() {
        CommonResponse<Map<String, String>> response = CommonResponse.success(Map.of("name", "도시락"));

        assertJson(response, """
                {"success":true,"data":{"name":"도시락"},"error":null}
                """);
    }

    // 2. 데이터가 없는 성공 응답: success=true, data=null, error=null
    @Test
    @DisplayName("데이터 없는 성공 응답의 data와 error null 유지")
    void 데이터_없는_성공_응답의_null_필드_유지() {
        assertJson(CommonResponse.noData(), """
                {"success":true,"data":null,"error":null}
                """);
    }

    // 3. 일반 실패 응답: 오류 코드, 메시지, null 필드 유지
    @Test
    @DisplayName("실패 응답의 오류 코드, 기본 안내와 null 필드 유지")
    void 실패_응답의_기본_오류_정보와_null_필드_유지() {
        CommonResponse<Void> response = CommonResponse.failure(ErrorResponse.of(ErrorCode.REQUEST_INVALID_FORMAT));

        assertJson(response, """
                {
                  "success":false,
                  "data":null,
                  "error":{
                    "code":"REQUEST_INVALID_FORMAT",
                    "message":"요청 형식이 올바르지 않습니다.",
                    "details":null
                  }
                }
                """);
    }

    // 4. 검증 오류 응답: 입력 항목별 상세 오류 정보 유지
    @Test
    @DisplayName("검증 오류 응답의 입력별 상세 안내 유지")
    void 검증_오류_응답의_입력별_상세_안내_유지() {
        ErrorResponse error = ErrorResponse.of(ErrorCode.VALIDATION_ERROR,
                "입력값을 확인해 주세요.", Map.of("email", "이메일 형식이 올바르지 않습니다."));

        assertJson(CommonResponse.failure(error), """
                {
                  "success":false,
                  "data":null,
                  "error":{
                    "code":"VALIDATION_ERROR",
                    "message":"입력값을 확인해 주세요.",
                    "details":{"email":"이메일 형식이 올바르지 않습니다."}
                  }
                }
                """);
    }

    // 5. 목록 응답: items와 totalCount 유지
    @Test
    @DisplayName("목록 응답의 items와 totalCount 형식 유지")
    void 목록_응답의_항목과_전체_건수_유지() {
        CommonResponse<ListResponse<String>> response =
                CommonResponse.success(ListResponse.of(List.of("양파", "당근")));

        assertJson(response, """
                {"success":true,"data":{"items":["양파","당근"],"totalCount":2},"error":null}
                """);
    }

    // 6. 빈 목록 응답: 빈 배열 []과 항목 수 0 유지
    @Test
    @DisplayName("빈 목록 응답의 빈 배열과 전체 건수 0 유지")
    void 빈_목록_응답의_빈_배열과_전체_건수_0_유지() {
        assertJson(CommonResponse.success(ListResponse.of(List.of())), """
                {"success":true,"data":{"items":[],"totalCount":0},"error":null}
                """);
    }

    // 실제 응답 객체를 JSON으로 변환한 후 예상 JSON과 비교
    private void assertJson(Object response, String expected) {
        JsonNode actual = mapper.readTree(mapper.writeValueAsString(response));

        assertThat(actual).isEqualTo(mapper.readTree(expected));
    }
}
