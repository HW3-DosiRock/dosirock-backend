package com.dosirock.recipe.controller;

import com.dosirock.global.response.CommonResponse;
import com.dosirock.global.security.AuthenticatedUser;
import com.dosirock.recipe.dto.RecipeResponse;
import com.dosirock.recipe.service.RecipeService;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// 메뉴별 상세 레시피의 최초 생성과 저장본 조회 API
@RestController
@RequiredArgsConstructor
@Tag(name = "레시피", description = "메뉴별 상세 조리법과 재료 준비 정보")
@SecurityRequirement(name = "bearerAuth")
@RequestMapping(value = "/api/meal-plans/menus", produces = MediaType.APPLICATION_JSON_VALUE)
public class RecipeController {

    // 최초 생성과 저장본 반환에서 공통으로 사용하는 성공 응답 예시
    private static final String RECIPE_EXAMPLE = """
            {"success":true,"data":{"menuId":1,"name":"달걀국","ingredients":[{"ingredientId":39,"name":"달걀","managementType":"QUANTITY","quantity":1,"unit":"개","availableQuantity":1,"shortageQuantity":0,"measurementHint":null}],"steps":[{"stepNumber":1,"instruction":"끓는 물에 푼 달걀을 넣어 충분히 익힌다.","ingredientIds":[39]}],"estimatedCost":0,"estimationStatus":"UNAVAILABLE","missingPriceIngredientIds":[39]},"error":null}
            """;

    // 소유 메뉴의 레시피 생성과 저장본 조회 처리
    private final RecipeService recipeService;

    // 상세 레시피 생성과 조회: POST /api/meal-plans/menus/{menuId}/recipe
    @Operation(summary = "상세 레시피 생성과 조회", description = """
            - 확정 전후 메뉴의 조리법을 처음 생성해 저장하고 이후에는 저장본 재사용
            - 재료 사용 가능량과 부족량, 메뉴 전체 예상 재료비는 현재 기준으로 계산
            - 요청 본문 없이 호출하며 계획과 재고 및 제안 이용 횟수는 변경하지 않음
            """)
    @ApiResponse(
            responseCode = "201",
            description = "레시피 최초 생성과 저장",
            useReturnTypeSchema = true,
            content = @Content(examples = @ExampleObject(name = "최초 생성", value = RECIPE_EXAMPLE))
    )
    @ApiResponse(
            responseCode = "200",
            description = "저장된 레시피 반환",
            useReturnTypeSchema = true,
            content = @Content(examples = @ExampleObject(name = "저장본", value = RECIPE_EXAMPLE))
    )
    @ApiResponse(
            responseCode = "400",
            description = "REQUEST_INVALID_FORMAT",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(
                            name = "REQUEST_INVALID_FORMAT",
                            value = """
                                    {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT","message":"요청 형식이 올바르지 않습니다.","details":null}}
                                    """
                    )
            )
    )
    @ApiResponse(
            responseCode = "401",
            description = "AUTH_ACCESS_TOKEN_INVALID",
            headers = @Header(name = "WWW-Authenticate", schema = @Schema(type = "string")),
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(
                            name = "AUTH_ACCESS_TOKEN_INVALID",
                            value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_TOKEN_INVALID","message":"인증이 필요합니다. 다시 로그인해 주세요.","details":null}}
                                    """
                    )
            )
    )
    @ApiResponse(
            responseCode = "404",
            description = "MEALPLAN_MENU_NOT_FOUND",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(
                            name = "MEALPLAN_MENU_NOT_FOUND",
                            value = """
                                    {"success":false,"data":null,"error":{"code":"MEALPLAN_MENU_NOT_FOUND","message":"메뉴를 찾을 수 없습니다.","details":null}}
                                    """
                    )
            )
    )
    @ApiResponse(
            responseCode = "409",
            description = "RECIPE_GENERATION_IN_PROGRESS",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(
                            name = "RECIPE_GENERATION_IN_PROGRESS",
                            value = """
                                    {"success":false,"data":null,"error":{"code":"RECIPE_GENERATION_IN_PROGRESS","message":"레시피를 생성하고 있습니다. 잠시 기다려 주세요.","details":null}}
                                    """
                    )
            )
    )
    @ApiResponse(
            responseCode = "502",
            description = "RECIPE_GENERATION_FAILED",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(
                            name = "RECIPE_GENERATION_FAILED",
                            value = """
                                    {"success":false,"data":null,"error":{"code":"RECIPE_GENERATION_FAILED","message":"레시피를 완성하지 못했습니다. 다시 시도해 주세요.","details":null}}
                                    """
                    )
            )
    )
    @ApiResponse(
            responseCode = "503",
            description = "RECIPE_GENERATION_UNAVAILABLE",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(
                            name = "RECIPE_GENERATION_UNAVAILABLE",
                            value = """
                                    {"success":false,"data":null,"error":{"code":"RECIPE_GENERATION_UNAVAILABLE","message":"일시적으로 레시피를 생성할 수 없습니다. 잠시 후 다시 시도해 주세요.","details":null}}
                                    """
                    )
            )
    )
    @ApiResponse(
            responseCode = "504",
            description = "RECIPE_GENERATION_TIMEOUT",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(
                            name = "RECIPE_GENERATION_TIMEOUT",
                            value = """
                                    {"success":false,"data":null,"error":{"code":"RECIPE_GENERATION_TIMEOUT","message":"생성 시간이 초과됐습니다. 다시 시도해 주세요.","details":null}}
                                    """
                    )
            )
    )
    @ApiResponse(
            responseCode = "500",
            description = "INTERNAL_SERVER_ERROR",
            content = @Content(
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(
                            name = "INTERNAL_SERVER_ERROR",
                            value = """
                                    {"success":false,"data":null,"error":{"code":"INTERNAL_SERVER_ERROR","message":"서버 오류가 발생했습니다.","details":null}}
                                    """
                    )
            )
    )
    @PostMapping("/{menuId}/recipe")
    public ResponseEntity<CommonResponse<RecipeResponse>> getOrCreate(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long menuId
    ) {
        var result = recipeService.getOrCreate(user.userId(), user.sessionId(), menuId);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(CommonResponse.success(result.response()));
    }
}
