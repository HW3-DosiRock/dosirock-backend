package com.dosirock.cooking.controller;

import com.dosirock.cooking.service.CookingService;
import com.dosirock.global.response.CommonResponse;
import com.dosirock.global.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.DayOfWeek;
import java.util.UUID;

// 확정된 하루 도시락의 조리 완료와 요청 키 재전송 API
@Tag(name = "조리", description = "요일별 조리 완료와 재고 차감")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping(value = "/api/meal-plans", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class CookingController {

    private final CookingService cookingService;

    // 하루 도시락 조리 완료: POST /api/meal-plans/{mealPlanId}/days/{dayOfWeek}/complete
    @Operation(summary = "조리 완료", description = """
            - 현재 대상 주의 확정 계획을 하루 전체 완료, 미래 요일의 사전 조리 허용
            - 재전송 시 같은 Idempotency-Key 사용, 이전 성공 응답 재사용
            - 보유량까지만 재고 차감, 기본 재료 미차감, 완료 취소 불가
            """)
    @ApiResponse(
            responseCode = "200",
            description = "조리 완료 또는 같은 요청의 이전 성공 응답",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                            @ExampleObject(name = "전체 산정", value = """
                                    {"success":true,"data":{"cookingRecordId":1,"completedAt":"2026-11-20T02:00:00Z",
                                    "estimatedCost":6000,"estimationStatus":"COMPLETE","missingPriceIngredientIds":[],
                                    "estimatedSavings":6000},"error":null}
                                    """),
                            @ExampleObject(name = "미산정", value = """
                                    {"success":true,"data":{"cookingRecordId":1,"completedAt":"2026-11-20T02:00:00Z",
                                    "estimatedCost":0,"estimationStatus":"UNAVAILABLE","missingPriceIngredientIds":[35],
                                    "estimatedSavings":null},"error":null}
                                    """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "400",
            description = "요일과 식별자, 요청 키 누락 또는 형식 오류",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                            @ExampleObject(name = "VALIDATION_ERROR", value = """
                                    {"success":false,"data":null,"error":{"code":"VALIDATION_ERROR",
                                    "message":"요청 값이 올바르지 않습니다.","details":{"dayOfWeek":"월요일부터 금요일까지 선택해 주세요."}}}
                                    """),
                            @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = """
                                    {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT",
                                    "message":"요청 형식이 올바르지 않습니다.","details":null}}
                                    """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "401",
            description = "Access 토큰 누락, 검증 실패 또는 종료된 세션",
            headers = @Header(
                    name = HttpHeaders.WWW_AUTHENTICATE,
                    description = "토큰 미제출 시 Bearer, 토큰 검증 실패 시 invalid_token 포함",
                    schema = @Schema(type = "string", example = "Bearer error=\"invalid_token\"")
            ),
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = """
                            {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_TOKEN_INVALID",
                            "message":"인증이 필요합니다. 다시 로그인해 주세요.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "404",
            description = "사용자 소유 계획 부재",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_NOT_FOUND", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_NOT_FOUND",
                            "message":"주간 계획을 찾을 수 없습니다.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "409",
            description = "확정 전 계획, 중복 완료, 대상 주 변경 또는 요청 키 충돌",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                            @ExampleObject(name = "COOKING_PLAN_NOT_CONFIRMED", value = """
                                    {"success":false,"data":null,"error":{"code":"COOKING_PLAN_NOT_CONFIRMED",
                                    "message":"주간 계획을 확정한 후 조리 완료해 주세요.","details":null}}
                                    """),
                            @ExampleObject(name = "COOKING_ALREADY_COMPLETED", value = """
                                    {"success":false,"data":null,"error":{"code":"COOKING_ALREADY_COMPLETED",
                                    "message":"이미 조리 완료한 요일입니다.","details":null}}
                                    """),
                            @ExampleObject(name = "MEALPLAN_WEEK_CHANGED", value = """
                                    {"success":false,"data":null,"error":{"code":"MEALPLAN_WEEK_CHANGED",
                                    "message":"계획 대상 주가 변경됐습니다. 다시 시도해 주세요.","details":null}}
                                    """),
                            @ExampleObject(name = "IDEMPOTENCY_KEY_CONFLICT", value = """
                                    {"success":false,"data":null,"error":{"code":"IDEMPOTENCY_KEY_CONFLICT",
                                    "message":"같은 요청 키로 다른 내용을 처리할 수 없습니다. 새 요청 키를 사용해 주세요.","details":null}}
                                    """)
                    }
            )
    )
    @PostMapping("/{mealPlanId}/days/{dayOfWeek}/complete")
    public ResponseEntity<String> complete(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long mealPlanId,
            @Parameter(schema = @Schema(allowableValues = {"MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY"}))
            @PathVariable DayOfWeek dayOfWeek,
            @Parameter(description = "같은 요청 재전송 시 유지할 UUID")
            @RequestHeader("Idempotency-Key") UUID key
    ) {
        String body = cookingService.complete(user.userId(), user.sessionId(), mealPlanId, dayOfWeek, key);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
