package com.dosirock.ingredient.controller;

import com.dosirock.global.response.CommonResponse;
import com.dosirock.global.response.ListResponse;
import com.dosirock.ingredient.dto.IngredientResponse;
import com.dosirock.ingredient.service.IngredientService;
import io.swagger.v3.oas.annotations.Operation;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// 로그인한 사용자가 사용할 서비스 공통 재료 목록 조회 API
@Tag(name = "재료", description = "서비스 공통 재료 목록과 관리 기준 조회")
@SecurityRequirement(name = "bearerAuth") // Swagger 인증 필요 표시, 실제 인증은 기존 JWT 필터에서 수행
@RestController
@RequestMapping(value = "/api/ingredients", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class IngredientController {

    private final IngredientService ingredientService;

    // 재료 ID 오름차순의 전체 목록 조회: GET /api/ingredients
    @Operation(summary = "재료 목록 조회", description = """
            - 재료 ID 오름차순의 전체 목록과 전체 개수 반환
            - 기본 재료의 보관 방법과 보관 일수는 null, 등록된 재료가 없으면 빈 목록 반환
            - 보관 방법은 권장 사용일 안내용 고정 기준이며 사용자 선택 및 변경 기능 없음
            """)
    @ApiResponse(
            responseCode = "200",
            description = "재료 목록 조회 성공",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = {
                            @ExampleObject(name = "재료 목록", value = """
                                    {"success":true,"data":{"items":[
                                    {"id":1,"name":"양파","category":"VEGETABLE","unit":"g",
                                    "decimalPlaces":0,"managementType":"QUANTITY",
                                    "storageMethod":"ROOM_TEMPERATURE","storageDays":14},
                                    {"id":2,"name":"배추","category":"VEGETABLE","unit":"개",
                                    "decimalPlaces":1,"managementType":"QUANTITY",
                                    "storageMethod":"REFRIGERATED","storageDays":5},
                                    {"id":3,"name":"맛김","category":"SEAFOOD","unit":"g",
                                    "decimalPlaces":0,"managementType":"QUANTITY",
                                    "storageMethod":"FROZEN","storageDays":30},
                                    {"id":4,"name":"마른멸치","category":"BASIC","unit":"g",
                                    "decimalPlaces":0,"managementType":"PRESENCE",
                                    "storageMethod":null,"storageDays":null},
                                    {"id":5,"name":"간장","category":"BASIC","unit":"ml",
                                    "decimalPlaces":0,"managementType":"PRESENCE",
                                    "storageMethod":null,"storageDays":null}],"totalCount":5},"error":null}
                                    """),
                            @ExampleObject(name = "빈 목록", value = """
                                    {"success":true,"data":{"items":[],"totalCount":0},"error":null}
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
    @GetMapping
    public CommonResponse<ListResponse<IngredientResponse>> getIngredients() {
        return CommonResponse.success(ListResponse.of(ingredientService.getIngredients()));
    }
}
