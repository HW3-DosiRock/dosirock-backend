package com.dosirock.inventory.controller;

import com.dosirock.global.response.CommonResponse;
import com.dosirock.global.response.ListResponse;
import com.dosirock.global.security.AuthenticatedUser;
import com.dosirock.inventory.dto.InventoryItemResponse;
import com.dosirock.inventory.dto.InventoryItemUpsertRequest;
import com.dosirock.inventory.dto.InventoryItemsUpsertRequest;
import com.dosirock.inventory.dto.InventoryPriorityItemResponse;
import com.dosirock.inventory.service.InventoryService;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

// 로그인한 사용자의 냉장고와 사용 우선순위 조회, 최종 보유 정보의 단건과 일괄 저장 및 삭제 API
@Tag(name = "냉장고", description = "재고와 사용 우선순위 조회, 최종 보유량 및 소비기한 저장, 구매 재료 일괄 저장, 재료 삭제")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping(value = "/api/inventory", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class InventoryController {

    private static final String SUCCESS_EXAMPLE = """
            {"success":true,"data":null,"error":null}
            """;
    private static final String REQUEST_FORMAT_EXAMPLE = """
            {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT",
            "message":"요청 형식이 올바르지 않습니다.","details":null}}
            """;
    private static final String NOT_FOUND_EXAMPLE = """
            {"success":false,"data":null,"error":{"code":"INGREDIENT_NOT_FOUND",
            "message":"재료를 찾을 수 없습니다.","details":null}}
            """;

    private static final String ACCESS_TOKEN_EXAMPLE = """
            {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_TOKEN_INVALID",
            "message":"인증이 필요합니다. 다시 로그인해 주세요.","details":null}}
            """;

    private final InventoryService inventoryService;

    // 내 냉장고 재료 목록 조회: GET /api/inventory
    @Operation(
            summary = "내 냉장고 조회",
            description = "재료 분류 코드와 분류 안의 표시 순서로 조회, 재고가 없으면 빈 목록 반환"
    )
    @ApiResponse(
            responseCode = "200",
            description = "내 냉장고 조회 성공",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(value = """
                            {"success":true,"data":{"items":[
                            {"ingredientId":57,"name":"간장","unit":"ml","managementType":"PRESENCE",
                            "quantity":null,"expirationDate":null,"present":true,"category":"BASIC",
                            "decimalPlaces":0,"storageMethod":null,"storageDays":null},
                            {"ingredientId":1,"name":"양파","unit":"g","managementType":"QUANTITY",
                            "quantity":300,"expirationDate":"2026-12-02","present":null,"category":"VEGETABLE",
                            "decimalPlaces":0,"storageMethod":"ROOM_TEMPERATURE","storageDays":14}
                            ],"totalCount":2},"error":null}
                            """)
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
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = ACCESS_TOKEN_EXAMPLE)
            )
    )
    @GetMapping
    public CommonResponse<ListResponse<InventoryItemResponse>> getMyItems(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return CommonResponse.success(ListResponse.of(inventoryService.getItems(user.userId())));
    }

    // 재료 사용 우선순위 조회: GET /api/inventory/priority
    @Operation(
            summary = "재료 사용 우선순위 조회",
            description = """
                    - 보유량이 양수이고 소비기한이 한국 날짜 기준 7일 뒤까지인 재료 조회, 지난 날짜 포함
                    - 소비기한과 재료 분류 및 표시 순서로 정렬
                    """
    )
    @ApiResponse(
            responseCode = "200",
            description = "사용 우선순위 조회 성공",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(value = """
                            {"success":true,"data":{"items":[
                            {"ingredientId":1,"name":"양파","quantity":300,"unit":"g",
                            "expirationDate":"2026-11-16","remainingDays":-2},
                            {"ingredientId":39,"name":"달걀","quantity":4,"unit":"개",
                            "expirationDate":"2026-11-25","remainingDays":7}
                            ],"totalCount":2},"error":null}
                            """)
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
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = ACCESS_TOKEN_EXAMPLE)
            )
    )
    @GetMapping("/priority")
    public CommonResponse<ListResponse<InventoryPriorityItemResponse>> getPriorityItems(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return CommonResponse.success(ListResponse.of(inventoryService.getPriorityItems(user.userId())));
    }

    // 재료의 최종 보유 정보 저장: PUT /api/inventory/{ingredientId}
    @Operation(
            summary = "재료 등록과 수정",
            description = """
                    - 입력한 최종 보유량으로 대체
                    - 신규 또는 변경한 소비기한은 한국 날짜 기준 오늘부터 24개월 뒤 달의 말일까지 허용
                    - 저장된 값과 같은 과거 소비기한 유지 가능
                    - 수량 0과 미보유 전환은 삭제 API 사용
                    """
    )
    @ApiResponse(
            responseCode = "201",
            description = "신규 재료 등록 완료",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(value = SUCCESS_EXAMPLE)
            )
    )
    @ApiResponse(
            responseCode = "200",
            description = "기존 재료 수정 완료",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(value = SUCCESS_EXAMPLE)
            )
    )
    @ApiResponse(
            responseCode = "400",
            description = "입력 검증 또는 요청 형식 오류",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                            @ExampleObject(name = "VALIDATION_ERROR", value = """
                                    {"success":false,"data":null,"error":{"code":"VALIDATION_ERROR",
                                    "message":"요청 값이 올바르지 않습니다.",
                                    "details":{"quantity":"재료의 허용 소수 자릿수를 초과했습니다."}}}
                                    """),
                            @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = REQUEST_FORMAT_EXAMPLE)
                    }
            )
    )
    @ApiResponse(
            responseCode = "404",
            description = "서비스 재료 목록에 없는 ID",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "INGREDIENT_NOT_FOUND", value = NOT_FOUND_EXAMPLE)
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
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = ACCESS_TOKEN_EXAMPLE)
            )
    )
    @PutMapping(value = "/{ingredientId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<CommonResponse<Void>> upsertItem(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user,
            @Parameter(description = "서비스 공통 재료 ID", example = "1") @PathVariable Long ingredientId,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    content = @Content(examples = {
                            @ExampleObject(name = "수량 재료", value = "{\"quantity\":300,\"expirationDate\":\"2026-12-02\"}"),
                            @ExampleObject(name = "기본 재료", value = "{\"present\":true}")
                    })
            )
            @Valid @RequestBody InventoryItemUpsertRequest request
    ) {
        boolean created = inventoryService.saveItem(
                user.userId(),
                user.sessionId(),
                ingredientId,
                request
        );
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.OK).body(CommonResponse.noData());
    }

    // 구매 재료의 최종 보유 정보 일괄 저장: POST /api/inventory
    @Operation(
            summary = "구매 재료 일괄 저장",
            description = """
                    - 단건 저장과 같은 입력 기준으로 최종 보유 정보 대체, 한 항목이라도 실패하면 전체 취소
                    - 요청에 없는 재료의 재고는 유지
                    - 같은 요청의 재전송에는 같은 요청 키 사용, 새로운 저장에는 새 요청 키 사용
                    - 같은 키와 내용은 7일간 이전 성공 응답 반환, 다른 내용은 409 응답
                    """
    )
    @ApiResponse(
            responseCode = "200",
            description = "일괄 저장 완료 또는 동일 요청의 이전 성공 응답",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(value = SUCCESS_EXAMPLE)
            )
    )
    @ApiResponse(
            responseCode = "400",
            description = "입력 검증 또는 요청 키와 본문의 형식 오류",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                            @ExampleObject(name = "VALIDATION_ERROR", value = """
                                    {"success":false,"data":null,"error":{"code":"VALIDATION_ERROR",
                                    "message":"요청 값이 올바르지 않습니다.",
                                    "details":{"items[0].quantity":"재료의 허용 소수 자릿수를 초과했습니다."}}}
                                    """),
                            @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = REQUEST_FORMAT_EXAMPLE)
                    }
            )
    )
    @ApiResponse(
            responseCode = "404",
            description = "서비스 재료 목록에 없는 ID",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "INGREDIENT_NOT_FOUND", value = """
                            {"success":false,"data":null,"error":{"code":"INGREDIENT_NOT_FOUND",
                            "message":"재료를 찾을 수 없습니다.",
                            "details":{"items[1].ingredientId":"등록되지 않은 재료입니다."}}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "409",
            description = "유효한 동일 요청 키에 다른 내용 제출",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "IDEMPOTENCY_KEY_CONFLICT", value = """
                            {"success":false,"data":null,"error":{"code":"IDEMPOTENCY_KEY_CONFLICT",
                            "message":"같은 요청 키로 다른 내용을 처리할 수 없습니다. 새 요청 키를 사용해 주세요.","details":null}}
                            """)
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
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = ACCESS_TOKEN_EXAMPLE)
            )
    )
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> upsertItems(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user,
            @Parameter(description = "같은 요청 재전송 시 유지할 UUID", example = "91cbb046-f5d9-4e7c-8b5b-926605bba10c")
            @RequestHeader("Idempotency-Key") UUID key,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    content = @Content(examples = @ExampleObject(value = """
                            {"items":[{"ingredientId":1,"quantity":300,"expirationDate":"2026-12-02"},
                            {"ingredientId":57,"present":true}]}
                            """))
            )
            @Valid @RequestBody InventoryItemsUpsertRequest request
    ) {
        String responseBody = inventoryService.saveItems(
                user.userId(),
                user.sessionId(),
                key,
                request
        );
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(responseBody);
    }

    // 내 냉장고의 재료 삭제: DELETE /api/inventory/{ingredientId}
    @Operation(
            summary = "재료 삭제",
            description = "서비스 재료 목록에 있는 ID라면 본인 재고 부재와 반복 삭제도 성공 처리"
    )
    @ApiResponse(
            responseCode = "200",
            description = "삭제 완료 또는 삭제할 본인 재고 없음",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(value = SUCCESS_EXAMPLE)
            )
    )
    @ApiResponse(
            responseCode = "400",
            description = "재료 ID 형식 오류",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = REQUEST_FORMAT_EXAMPLE)
            )
    )
    @ApiResponse(
            responseCode = "404",
            description = "서비스 재료 목록에 없는 ID",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "INGREDIENT_NOT_FOUND", value = NOT_FOUND_EXAMPLE)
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
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = ACCESS_TOKEN_EXAMPLE)
            )
    )
    @DeleteMapping("/{ingredientId}")
    public CommonResponse<Void> deleteItem(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user,
            @Parameter(description = "서비스 공통 재료 ID", example = "1") @PathVariable Long ingredientId
    ) {
        inventoryService.deleteItem(user.userId(), user.sessionId(), ingredientId);
        return CommonResponse.noData();
    }
}
