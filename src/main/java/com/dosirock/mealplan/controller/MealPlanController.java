package com.dosirock.mealplan.controller;

import com.dosirock.global.response.CommonResponse;
import com.dosirock.global.security.AuthenticatedUser;
import com.dosirock.mealplan.dto.CreateMealPlanRequest;
import com.dosirock.mealplan.dto.CurrentMealPlanResponse;
import com.dosirock.mealplan.dto.MealPlanShortageResponse;
import com.dosirock.mealplan.service.MealPlanService;
import com.dosirock.mealplan.service.MealPlanShortageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.DayOfWeek;

// 주간 계획의 생성과 조회, 다시 제안과 확정 및 부족 재료 조회 API
@RestController
@RequiredArgsConstructor
@Tag(name = "주간 계획", description = "주간 계획과 부족 재료 조회 및 계획 관리")
@SecurityRequirement(name = "bearerAuth")
@RequestMapping(value = "/api/meal-plans", produces = MediaType.APPLICATION_JSON_VALUE)
public class MealPlanController {

    // 주간 계획의 생성과 조회, 다시 제안 및 확정 처리
    private final MealPlanService mealPlanService;
    // 현재 재고를 반영한 부족 재료와 예상 비용 및 구매 링크 조회
    private final MealPlanShortageService mealPlanShortageService;

    // 이번 주 계획 조회: GET /api/meal-plans/current
    @Operation(summary = "이번 주 계획 조회", description = """
            - 한국 시간 기준 토요일 00:00부터 다음 주 계획 조회
            - 계획은 자동 생성하지 않으며 냉장고를 비워도 기존 계획 유지
            """)
    @ApiResponse(
            responseCode = "200",
            description = "대상 주 계획과 보유 재료 여부 및 일일 이용 정보",
            useReturnTypeSchema = true,
            content = @Content(examples = @ExampleObject(value = """
                    {"success":true,"data":{"hasInventory":false,"status":"NONE","weekStartDate":"2026-11-23","defaultSelectedDate":"2026-11-23","plan":null,"remainingDailyCount":15,"remainingWeeklyResuggestionCount":2,"resetsAt":"2026-11-23T15:00:00Z"},"error":null}
                    """))
    )
    @ApiResponse(
            responseCode = "401",
            description = "AUTH_ACCESS_TOKEN_INVALID",
            headers = @Header(name = "WWW-Authenticate", schema = @Schema(type = "string")),
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = """
                            {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_TOKEN_INVALID","message":"인증이 필요합니다. 다시 로그인해 주세요.","details":null}}
                            """)
            )
    )
    @GetMapping("/current")
    public CommonResponse<CurrentMealPlanResponse> getCurrentMealPlan(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return CommonResponse.success(mealPlanService.getCurrent(user.userId()));
    }

    // 부족 재료 조회: GET /api/meal-plans/{mealPlanId}/shortages
    @Operation(summary = "부족 재료 조회", description = """
            - 확정 전후 계획의 주간 필요량과 현재 재고로 부족분 계산
            - 예상 비용은 부족한 사용량 기준이며 실제 포장 구매금액과 구분
            - 조회는 재고와 계획 및 이용 횟수를 변경하지 않음
            """)
    @ApiResponse(
            responseCode = "200",
            description = "부족 재료와 예상 비용 및 구매 링크",
            useReturnTypeSchema = true,
            content = @Content(examples = {
                    @ExampleObject(name = "전체 산정", value = """
                            {"success":true,"data":{"items":[{"ingredientId":38,"name":"마른미역","amount":10,"unit":"g","managementType":"QUANTITY","menuNames":["미역국"],"priceInfo":{"price":2980,"baseQuantity":50,"unit":"g","source":"REFERENCE_SURVEY","surveyDate":"2026-11-20","status":"AVAILABLE"},"purchaseUrl":"https://link.coupang.com/a/iPFAXR5G4O"}],"totalCost":596,"costEstimationStatus":"COMPLETE","missingPriceIngredientIds":[]},"error":null}
                            """),
                    @ExampleObject(name = "부분 산정", value = """
                            {"success":true,"data":{"items":[{"ingredientId":1,"name":"양파","amount":50,"unit":"g","managementType":"QUANTITY","menuNames":["양파미역국"],"priceInfo":{"price":null,"baseQuantity":null,"unit":null,"source":"AT","surveyDate":null,"status":"UNAVAILABLE"},"purchaseUrl":"https://link.coupang.com/a/iSBuV5gSrY"},{"ingredientId":38,"name":"마른미역","amount":10,"unit":"g","managementType":"QUANTITY","menuNames":["양파미역국"],"priceInfo":{"price":2980,"baseQuantity":50,"unit":"g","source":"REFERENCE_SURVEY","surveyDate":"2026-11-20","status":"AVAILABLE"},"purchaseUrl":"https://link.coupang.com/a/iPFAXR5G4O"}],"totalCost":596,"costEstimationStatus":"PARTIAL","missingPriceIngredientIds":[1]},"error":null}
                            """),
                    @ExampleObject(name = "미산정", value = """
                            {"success":true,"data":{"items":[{"ingredientId":1,"name":"양파","amount":50,"unit":"g","managementType":"QUANTITY","menuNames":["양파볶음"],"priceInfo":{"price":null,"baseQuantity":null,"unit":null,"source":"AT","surveyDate":null,"status":"UNAVAILABLE"},"purchaseUrl":"https://link.coupang.com/a/iSBuV5gSrY"}],"totalCost":0,"costEstimationStatus":"UNAVAILABLE","missingPriceIngredientIds":[1]},"error":null}
                            """),
                    @ExampleObject(name = "부족 재료 없음", value = """
                            {"success":true,"data":{"items":[],"totalCost":0,"costEstimationStatus":"COMPLETE","missingPriceIngredientIds":[]},"error":null}
                            """)
            })
    )
    @ApiResponse(
            responseCode = "400",
            description = "REQUEST_INVALID_FORMAT",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = """
                            {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT","message":"요청 형식이 올바르지 않습니다.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "401",
            description = "AUTH_ACCESS_TOKEN_INVALID",
            headers = @Header(name = "WWW-Authenticate", schema = @Schema(type = "string")),
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = """
                            {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_TOKEN_INVALID","message":"인증이 필요합니다. 다시 로그인해 주세요.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "404",
            description = "MEALPLAN_NOT_FOUND",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_NOT_FOUND", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_NOT_FOUND","message":"주간 계획을 찾을 수 없습니다.","details":null}}
                            """)
            )
    )
    @GetMapping("/{mealPlanId}/shortages")
    public CommonResponse<MealPlanShortageResponse> getShortages(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user,
            @Parameter(description = "조회 또는 생성 응답의 계획 식별자", example = "1")
            @PathVariable Long mealPlanId
    ) {
        return CommonResponse.success(mealPlanShortageService.getShortages(user.userId(), mealPlanId));
    }

    // 주간 계획 생성: POST /api/meal-plans
    @Operation(summary = "주간 계획 생성", description = """
            - 보유 재료와 추천 조건으로 월~금 계획을 생성해 DRAFT로 저장
            - 대상 주에 계획이 없는 경우에만 생성
            - 전체 제안 하루 15회, 성공한 요청만 1회 사용
            - AI 생성 제한 180초, 앱의 해당 요청 대기는 200초로 설정
            """)
    @ApiResponse(
            responseCode = "201",
            description = "저장한 주간 계획과 남은 일일 이용 정보",
            useReturnTypeSchema = true,
            content = @Content(examples = @ExampleObject(value = """
                    {"success":true,"data":{"hasInventory":true,"status":"DRAFT","weekStartDate":"2026-11-23","defaultSelectedDate":"2026-11-23","plan":{"mealPlanId":1,"priorityIngredientIds":[1],"preferredIngredientIds":[],"includeSoup":false,"days":[{"dayOfWeek":"MONDAY","date":"2026-11-23","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":1,"name":"양파달걀볶음밥","cookMinutes":15,"ingredients":[{"ingredientId":1,"name":"양파","amount":50,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"},{"ingredientId":57,"name":"간장","amount":5,"unit":"ml"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false},{"dayOfWeek":"TUESDAY","date":"2026-11-24","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":2,"name":"달걀덮밥","cookMinutes":15,"ingredients":[{"ingredientId":1,"name":"양파","amount":50,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"},{"ingredientId":57,"name":"간장","amount":5,"unit":"ml"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false},{"dayOfWeek":"WEDNESDAY","date":"2026-11-25","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":3,"name":"양파덮밥","cookMinutes":15,"ingredients":[{"ingredientId":1,"name":"양파","amount":50,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"},{"ingredientId":57,"name":"간장","amount":5,"unit":"ml"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false},{"dayOfWeek":"THURSDAY","date":"2026-11-26","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":4,"name":"김치볶음밥","cookMinutes":15,"ingredients":[{"ingredientId":42,"name":"김치","amount":80,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false},{"dayOfWeek":"FRIDAY","date":"2026-11-27","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":5,"name":"김치비빔밥","cookMinutes":15,"ingredients":[{"ingredientId":42,"name":"김치","amount":80,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false}]},"remainingDailyCount":14,"remainingWeeklyResuggestionCount":2,"resetsAt":"2026-11-23T15:00:00Z"},"error":null}
                    """))
    )
    @ApiResponse(
            responseCode = "400",
            description = "입력 검증 또는 요청 형식 오류",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                        @ExampleObject(name = "VALIDATION_ERROR", value = """
                            {"success":false,"data":null,"error":{"code":"VALIDATION_ERROR","message":"추천 조건을 확인해 주세요.","details":{"priorityIngredientIds":"같은 재료를 중복으로 선택할 수 없습니다."}}}
                            """),
                        @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = """
                            {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT","message":"요청 형식이 올바르지 않습니다.","details":null}}
                            """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "401",
            description = "AUTH_ACCESS_TOKEN_INVALID",
            headers = @Header(name = "WWW-Authenticate", schema = @Schema(type = "string")),
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = """
                            {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_TOKEN_INVALID","message":"인증이 필요합니다. 다시 로그인해 주세요.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "404",
            description = "INGREDIENT_NOT_FOUND",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "INGREDIENT_NOT_FOUND", value = """
                            {"success":false,"data":null,"error":{"code":"INGREDIENT_NOT_FOUND","message":"재료를 찾을 수 없습니다.","details":{"preferredIngredientIds":"등록되지 않은 재료입니다."}}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "409",
            description = "기존 계획 또는 생성 진행 중, 재료 부재와 대상 주 변경",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                        @ExampleObject(name = "MEALPLAN_ALREADY_EXISTS", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_ALREADY_EXISTS","message":"이미 생성된 주간 계획이 있습니다. 계획을 다시 조회해 주세요.","details":null}}
                            """),
                        @ExampleObject(name = "MEALPLAN_GENERATION_IN_PROGRESS", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_GENERATION_IN_PROGRESS","message":"주간 계획을 생성하고 있습니다. 잠시 기다려 주세요.","details":null}}
                            """),
                        @ExampleObject(name = "MEALPLAN_INVENTORY_EMPTY", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_INVENTORY_EMPTY","message":"냉장고에 재료를 등록한 후 다시 시도해 주세요.","details":null}}
                            """),
                        @ExampleObject(name = "MEALPLAN_WEEK_CHANGED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_WEEK_CHANGED","message":"계획 대상 주가 변경됐습니다. 다시 시도해 주세요.","details":null}}
                            """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "429",
            description = "MEALPLAN_DAILY_LIMIT_EXCEEDED",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_DAILY_LIMIT_EXCEEDED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_DAILY_LIMIT_EXCEEDED","message":"오늘의 총 제안 횟수를 모두 사용했습니다. 내일 다시 이용해 주세요.","details":{"resetsAt":"2026-11-23T15:00:00Z"}}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "500",
            description = "INTERNAL_SERVER_ERROR",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "INTERNAL_SERVER_ERROR", value = """
                            {"success":false,"data":null,"error":{"code":"INTERNAL_SERVER_ERROR","message":"서버 오류가 발생했습니다.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "502",
            description = "MEALPLAN_GENERATION_FAILED",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_GENERATION_FAILED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_GENERATION_FAILED","message":"제안을 완성하지 못했습니다. 다시 시도해 주세요.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "503",
            description = "MEALPLAN_GENERATION_UNAVAILABLE",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_GENERATION_UNAVAILABLE", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_GENERATION_UNAVAILABLE","message":"일시적으로 제안을 생성할 수 없습니다. 잠시 후 다시 시도해 주세요.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "504",
            description = "MEALPLAN_GENERATION_TIMEOUT",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_GENERATION_TIMEOUT", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_GENERATION_TIMEOUT","message":"생성 시간이 초과됐습니다. 다시 시도해 주세요.","details":null}}
                            """)
            )
    )
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public CommonResponse<CurrentMealPlanResponse> createMealPlan(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    content = @Content(examples = @ExampleObject(value = """
                            {"priorityIngredientIds":[1],"preferredIngredientIds":[],"includeSoup":false}
                            """))
            )
            @Valid @RequestBody CreateMealPlanRequest request
    ) {
        return CommonResponse.success(mealPlanService.create(user.userId(), user.sessionId(), request));
    }

    // 주간 계획 다시 제안: POST /api/meal-plans/{mealPlanId}/regenerate
    @Operation(summary = "주간 계획 다시 제안", description = """
            - 확정 전 계획의 월~금 전체 구성을 요청한 추천 조건으로 교체
            - 계획과 요일 ID는 유지하고 교체한 메뉴에는 새 ID 부여
            - 보유 재료가 있는 현재 대상 주의 계획만 변경 가능
            - 전체 제안 하루 15회와 주간 계획 다시 제안 하루 2회 제한, 성공 시 각각 1회 사용
            - AI 생성 제한 180초, 앱의 해당 요청 대기는 200초로 설정
            """)
    @ApiResponse(
            responseCode = "200",
            description = "교체한 주간 계획과 남은 일일 이용 정보",
            useReturnTypeSchema = true,
            content = @Content(examples = @ExampleObject(value = """
                    {"success":true,"data":{"hasInventory":true,"status":"DRAFT","weekStartDate":"2026-11-23","defaultSelectedDate":"2026-11-23","plan":{"mealPlanId":1,"priorityIngredientIds":[1],"preferredIngredientIds":[],"includeSoup":false,"days":[{"dayOfWeek":"MONDAY","date":"2026-11-23","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":1,"name":"양파달걀볶음밥","cookMinutes":15,"ingredients":[{"ingredientId":1,"name":"양파","amount":50,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"},{"ingredientId":57,"name":"간장","amount":5,"unit":"ml"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false},{"dayOfWeek":"TUESDAY","date":"2026-11-24","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":2,"name":"달걀덮밥","cookMinutes":15,"ingredients":[{"ingredientId":1,"name":"양파","amount":50,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"},{"ingredientId":57,"name":"간장","amount":5,"unit":"ml"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false},{"dayOfWeek":"WEDNESDAY","date":"2026-11-25","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":3,"name":"양파덮밥","cookMinutes":15,"ingredients":[{"ingredientId":1,"name":"양파","amount":50,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"},{"ingredientId":57,"name":"간장","amount":5,"unit":"ml"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false},{"dayOfWeek":"THURSDAY","date":"2026-11-26","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":4,"name":"김치볶음밥","cookMinutes":15,"ingredients":[{"ingredientId":42,"name":"김치","amount":80,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false},{"dayOfWeek":"FRIDAY","date":"2026-11-27","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":5,"name":"김치비빔밥","cookMinutes":15,"ingredients":[{"ingredientId":42,"name":"김치","amount":80,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false}]},"remainingDailyCount":13,"remainingWeeklyResuggestionCount":1,"resetsAt":"2026-11-23T15:00:00Z"},"error":null}
                    """))
    )
    @ApiResponse(
            responseCode = "400",
            description = "입력 검증 또는 요청 형식 오류",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                        @ExampleObject(name = "VALIDATION_ERROR", value = """
                            {"success":false,"data":null,"error":{"code":"VALIDATION_ERROR","message":"추천 조건을 확인해 주세요.","details":{"priorityIngredientIds":"같은 재료를 중복으로 선택할 수 없습니다."}}}
                            """),
                        @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = """
                            {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT","message":"요청 형식이 올바르지 않습니다.","details":null}}
                            """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "401",
            description = "AUTH_ACCESS_TOKEN_INVALID",
            headers = @Header(name = "WWW-Authenticate", schema = @Schema(type = "string")),
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = """
                            {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_TOKEN_INVALID","message":"인증이 필요합니다. 다시 로그인해 주세요.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "404",
            description = "MEALPLAN_NOT_FOUND, INGREDIENT_NOT_FOUND",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                        @ExampleObject(name = "MEALPLAN_NOT_FOUND", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_NOT_FOUND","message":"주간 계획을 찾을 수 없습니다.","details":null}}
                            """),
                        @ExampleObject(name = "INGREDIENT_NOT_FOUND", value = """
                            {"success":false,"data":null,"error":{"code":"INGREDIENT_NOT_FOUND","message":"재료를 찾을 수 없습니다.","details":{"preferredIngredientIds":"등록되지 않은 재료입니다."}}}
                            """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "409",
            description = "계획 확정 또는 동시 변경, 생성 진행 중, 재료 부재와 대상 주 변경",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                        @ExampleObject(name = "MEALPLAN_CONCURRENTLY_MODIFIED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_CONCURRENTLY_MODIFIED","message":"주간 계획이 변경됐습니다. 계획을 다시 조회해 주세요.","details":null}}
                            """),
                        @ExampleObject(name = "MEALPLAN_ALREADY_CONFIRMED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_ALREADY_CONFIRMED","message":"확정한 주간 계획은 변경할 수 없습니다.","details":null}}
                            """),
                        @ExampleObject(name = "MEALPLAN_GENERATION_IN_PROGRESS", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_GENERATION_IN_PROGRESS","message":"주간 계획을 생성하고 있습니다. 잠시 기다려 주세요.","details":null}}
                            """),
                        @ExampleObject(name = "MEALPLAN_INVENTORY_EMPTY", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_INVENTORY_EMPTY","message":"냉장고에 재료를 등록한 후 다시 시도해 주세요.","details":null}}
                            """),
                        @ExampleObject(name = "MEALPLAN_WEEK_CHANGED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_WEEK_CHANGED","message":"계획 대상 주가 변경됐습니다. 다시 시도해 주세요.","details":null}}
                            """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "429",
            description = "MEALPLAN_DAILY_LIMIT_EXCEEDED, MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                        @ExampleObject(name = "MEALPLAN_DAILY_LIMIT_EXCEEDED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_DAILY_LIMIT_EXCEEDED","message":"오늘의 총 제안 횟수를 모두 사용했습니다. 내일 다시 이용해 주세요.","details":{"resetsAt":"2026-11-23T15:00:00Z"}}}
                            """),
                        @ExampleObject(name = "MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED","message":"오늘은 주간 계획을 더 바꿀 수 없습니다. 내일 다시 이용해 주세요.","details":{"resetsAt":"2026-11-23T15:00:00Z"}}}
                            """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "500",
            description = "INTERNAL_SERVER_ERROR",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "INTERNAL_SERVER_ERROR", value = """
                            {"success":false,"data":null,"error":{"code":"INTERNAL_SERVER_ERROR","message":"서버 오류가 발생했습니다.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "502",
            description = "MEALPLAN_GENERATION_FAILED",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_GENERATION_FAILED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_GENERATION_FAILED","message":"제안을 완성하지 못했습니다. 다시 시도해 주세요.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "503",
            description = "MEALPLAN_GENERATION_UNAVAILABLE",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_GENERATION_UNAVAILABLE", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_GENERATION_UNAVAILABLE","message":"일시적으로 제안을 생성할 수 없습니다. 잠시 후 다시 시도해 주세요.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "504",
            description = "MEALPLAN_GENERATION_TIMEOUT",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_GENERATION_TIMEOUT", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_GENERATION_TIMEOUT","message":"생성 시간이 초과됐습니다. 다시 시도해 주세요.","details":null}}
                            """)
            )
    )
    @PostMapping(value = "/{mealPlanId}/regenerate", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonResponse<CurrentMealPlanResponse> regenerateMealPlan(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user,
            @Parameter(description = "주간 계획 ID", example = "1") @PathVariable Long mealPlanId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    content = @Content(examples = @ExampleObject(value = """
                            {"priorityIngredientIds":[1],"preferredIngredientIds":[],"includeSoup":false}
                            """))
            )
            @Valid @RequestBody CreateMealPlanRequest request
    ) {
        return CommonResponse.success(mealPlanService.regenerate(user.userId(), user.sessionId(), mealPlanId, request));
    }

    // 요일별 계획 다시 제안: POST /api/meal-plans/{mealPlanId}/days/{dayOfWeek}/regenerate
    @Operation(summary = "요일별 계획 다시 제안", description = """
            - 저장된 추천 조건을 유지하고, 선택한 요일의 확정 전 계획 교체 (다른 요일 영향 X)
            - 전체 제안 하루 15회와 해당 요일 다시 제안 하루 2회 제한, 성공 시 각각 1회 사용
            - AI 생성 제한 180초, 앱의 해당 요청 대기는 200초로 설정
            """)
    @ApiResponse(
            responseCode = "200",
            description = "선택한 요일을 교체한 주간 계획과 남은 일일 이용 정보",
            useReturnTypeSchema = true,
            content = @Content(examples = @ExampleObject(value = """
                    {"success":true,"data":{"hasInventory":true,"status":"DRAFT","weekStartDate":"2026-11-23","defaultSelectedDate":"2026-11-23","plan":{"mealPlanId":1,"priorityIngredientIds":[1],"preferredIngredientIds":[],"includeSoup":false,"days":[{"dayOfWeek":"MONDAY","date":"2026-11-23","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":6,"name":"양파달걀비빔밥","cookMinutes":15,"ingredients":[{"ingredientId":1,"name":"양파","amount":50,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"},{"ingredientId":57,"name":"간장","amount":5,"unit":"ml"}]}],"readySides":[],"remainingResuggestionCount":1,"completed":false},{"dayOfWeek":"TUESDAY","date":"2026-11-24","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":2,"name":"달걀덮밥","cookMinutes":15,"ingredients":[{"ingredientId":1,"name":"양파","amount":50,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"},{"ingredientId":57,"name":"간장","amount":5,"unit":"ml"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false},{"dayOfWeek":"WEDNESDAY","date":"2026-11-25","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":3,"name":"양파덮밥","cookMinutes":15,"ingredients":[{"ingredientId":1,"name":"양파","amount":50,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"},{"ingredientId":57,"name":"간장","amount":5,"unit":"ml"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false},{"dayOfWeek":"THURSDAY","date":"2026-11-26","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":4,"name":"김치볶음밥","cookMinutes":15,"ingredients":[{"ingredientId":42,"name":"김치","amount":80,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false},{"dayOfWeek":"FRIDAY","date":"2026-11-27","type":"ONE","totalCookMinutes":15,"soup":null,"dishes":[{"menuId":5,"name":"김치비빔밥","cookMinutes":15,"ingredients":[{"ingredientId":42,"name":"김치","amount":80,"unit":"g"},{"ingredientId":39,"name":"달걀","amount":1,"unit":"개"}]}],"readySides":[],"remainingResuggestionCount":2,"completed":false}]},"remainingDailyCount":13,"remainingWeeklyResuggestionCount":2,"resetsAt":"2026-11-23T15:00:00Z"},"error":null}
                    """))
    )
    @ApiResponse(
            responseCode = "400",
            description = "입력 검증 또는 요청 형식 오류",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                        @ExampleObject(name = "VALIDATION_ERROR", value = """
                            {"success":false,"data":null,"error":{"code":"VALIDATION_ERROR","message":"다시 제안할 요일을 확인해 주세요.","details":{"dayOfWeek":"월요일부터 금요일까지 선택해 주세요."}}}
                            """),
                        @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = """
                            {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT","message":"요청 형식이 올바르지 않습니다.","details":null}}
                            """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "401",
            description = "AUTH_ACCESS_TOKEN_INVALID",
            headers = @Header(name = "WWW-Authenticate", schema = @Schema(type = "string")),
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = """
                            {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_TOKEN_INVALID","message":"인증이 필요합니다. 다시 로그인해 주세요.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "404",
            description = "MEALPLAN_NOT_FOUND",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_NOT_FOUND", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_NOT_FOUND","message":"주간 계획을 찾을 수 없습니다.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "409",
            description = "계획 확정 또는 동시 변경, 생성 진행 중, 재료 부재와 대상 주 변경",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                        @ExampleObject(name = "MEALPLAN_CONCURRENTLY_MODIFIED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_CONCURRENTLY_MODIFIED","message":"주간 계획이 변경됐습니다. 계획을 다시 조회해 주세요.","details":null}}
                            """),
                        @ExampleObject(name = "MEALPLAN_ALREADY_CONFIRMED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_ALREADY_CONFIRMED","message":"확정한 주간 계획은 변경할 수 없습니다.","details":null}}
                            """),
                        @ExampleObject(name = "MEALPLAN_GENERATION_IN_PROGRESS", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_GENERATION_IN_PROGRESS","message":"주간 계획을 생성하고 있습니다. 잠시 기다려 주세요.","details":null}}
                            """),
                        @ExampleObject(name = "MEALPLAN_INVENTORY_EMPTY", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_INVENTORY_EMPTY","message":"냉장고에 재료를 등록한 후 다시 시도해 주세요.","details":null}}
                            """),
                        @ExampleObject(name = "MEALPLAN_WEEK_CHANGED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_WEEK_CHANGED","message":"계획 대상 주가 변경됐습니다. 다시 시도해 주세요.","details":null}}
                            """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "429",
            description = "MEALPLAN_DAILY_LIMIT_EXCEEDED, MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                        @ExampleObject(name = "MEALPLAN_DAILY_LIMIT_EXCEEDED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_DAILY_LIMIT_EXCEEDED","message":"오늘의 총 제안 횟수를 모두 사용했습니다. 내일 다시 이용해 주세요.","details":{"resetsAt":"2026-11-23T15:00:00Z"}}}
                            """),
                        @ExampleObject(name = "MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_RESUGGESTION_LIMIT_EXCEEDED","message":"오늘은 월요일 메뉴를 더 바꿀 수 없습니다. 내일 다시 이용해 주세요.","details":{"resetsAt":"2026-11-23T15:00:00Z"}}}
                            """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "500",
            description = "INTERNAL_SERVER_ERROR",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "INTERNAL_SERVER_ERROR", value = """
                            {"success":false,"data":null,"error":{"code":"INTERNAL_SERVER_ERROR","message":"서버 오류가 발생했습니다.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "502",
            description = "MEALPLAN_GENERATION_FAILED",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_GENERATION_FAILED", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_GENERATION_FAILED","message":"제안을 완성하지 못했습니다. 다시 시도해 주세요.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "503",
            description = "MEALPLAN_GENERATION_UNAVAILABLE",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_GENERATION_UNAVAILABLE", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_GENERATION_UNAVAILABLE","message":"일시적으로 제안을 생성할 수 없습니다. 잠시 후 다시 시도해 주세요.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "504",
            description = "MEALPLAN_GENERATION_TIMEOUT",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_GENERATION_TIMEOUT", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_GENERATION_TIMEOUT","message":"생성 시간이 초과됐습니다. 다시 시도해 주세요.","details":null}}
                            """)
            )
    )
    @PostMapping("/{mealPlanId}/days/{dayOfWeek}/regenerate")
    public CommonResponse<CurrentMealPlanResponse> regenerateDayMealPlan(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user,
            @Parameter(description = "주간 계획 ID", example = "1") @PathVariable Long mealPlanId,
            @Parameter(description = "다시 제안할 요일", example = "MONDAY", schema = @Schema(
                    allowableValues = {"MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY"}
            ))
            @PathVariable DayOfWeek dayOfWeek
    ) {
        return CommonResponse.success(mealPlanService.regenerateDay(
                user.userId(),
                user.sessionId(),
                mealPlanId,
                dayOfWeek
        ));
    }

    // 주간 계획 확정: POST /api/meal-plans/{mealPlanId}/confirm
    @Operation(summary = "주간 계획 확정", description = """
            - 이미 확정한 계획의 재요청도 변경 없이 성공
            - 확정 취소 미제공
            - 재고와 일일 이용 횟수 유지
            """)
    @ApiResponse(
            responseCode = "200",
            description = "확정 완료",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(value = """
                            {"success":true,"data":null,"error":null}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "400",
            description = "REQUEST_INVALID_FORMAT",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = """
                            {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT","message":"요청 형식이 올바르지 않습니다.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "401",
            description = "AUTH_ACCESS_TOKEN_INVALID",
            headers = @Header(name = "WWW-Authenticate", schema = @Schema(type = "string")),
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = """
                            {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_TOKEN_INVALID","message":"인증이 필요합니다. 다시 로그인해 주세요.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "404",
            description = "MEALPLAN_NOT_FOUND",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "MEALPLAN_NOT_FOUND", value = """
                            {"success":false,"data":null,"error":{"code":"MEALPLAN_NOT_FOUND","message":"주간 계획을 찾을 수 없습니다.","details":null}}
                            """)
            )
    )
    @PostMapping("/{mealPlanId}/confirm")
    public CommonResponse<Void> confirm(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user,
            @Parameter(description = "조회 또는 생성 응답의 계획 식별자", example = "1")
            @PathVariable Long mealPlanId
    ) {
        mealPlanService.confirm(user.userId(), user.sessionId(), mealPlanId);
        return CommonResponse.noData();
    }
}
