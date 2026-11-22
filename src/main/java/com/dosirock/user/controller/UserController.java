package com.dosirock.user.controller;

import com.dosirock.cooking.dto.CookingSummaryResponse;
import com.dosirock.cooking.service.CookingSummaryService;
import com.dosirock.global.response.CommonResponse;
import com.dosirock.global.security.AuthenticatedUser;
import com.dosirock.user.dto.UserDiningOutCostUpdateRequest;
import com.dosirock.user.dto.UserNicknameUpdateRequest;
import com.dosirock.user.dto.UserPasswordChangeRequest;
import com.dosirock.user.dto.UserResponse;
import com.dosirock.user.service.UserService;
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
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// 로그인한 사용자의 내 정보와 이번 달 요약 조회, 계정 정보 및 개인 설정 변경, 회원 탈퇴 API
@Tag(name = "마이페이지", description = "내 정보와 이번 달 요약 조회, 닉네임과 비밀번호 및 외식 기준 금액 변경, 회원 탈퇴")
@SecurityRequirement(name = "bearerAuth") // 전체 API의 인증 필요 표시, 실제 인증은 Security 필터에서 수행
@RestController
@RequestMapping(value = "/api/users/me", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class UserController {

    private static final String SUCCESS_EXAMPLE = """
            {"success":true,"data":null,"error":null}
            """;
    private static final String REQUEST_FORMAT_EXAMPLE = """
            {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT",
            "message":"요청 형식이 올바르지 않습니다.","details":null}}
            """;
    private static final String ACCESS_TOKEN_EXAMPLE = """
            {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_TOKEN_INVALID",
            "message":"인증이 필요합니다. 다시 로그인해 주세요.","details":null}}
            """;

    private final UserService userService;
    // 이번 달 조리 완료 횟수와 저장된 예상 절약액 조회
    private final CookingSummaryService cookingSummaryService;

    // 내 정보 조회: GET /api/users/me
    @Operation(summary = "내 정보 조회")
    @ApiResponse(
            responseCode = "200",
            description = "내 정보 조회 성공",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(value = """
                            {"success":true,"data":{"email":"user@example.com",
                            "nickname":"돌멩이1","diningOutCost":12000},"error":null}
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
    public CommonResponse<UserResponse> getMyInfo(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user
    ) {
        // JWT와 현재 세션 검증을 마친 사용자의 정보 반환
        return CommonResponse.success(userService.getMyInfo(user.userId()));
    }

    // 이번 달 조리 완료 횟수와 예상 절약액 조회: GET /api/users/me/summary
    @Operation(summary = "이번 달 요약 조회", description = """
            - 한국 기준 실제 조리 완료 월의 횟수와 예상 절약액 제공
            - 부분 산정 절약액과 음수 포함, 미산정 절약액 제외
            """)
    @ApiResponse(
            responseCode = "200",
            description = "이번 달 요약 조회 성공",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = {
                            @ExampleObject(name = "완료 기록 있음", value = """
                                    {"success":true,"data":{"month":"2026-11","completedCount":5,
                                    "estimatedSavings":18000,"partialEstimationCount":1,
                                    "unavailableEstimationCount":1},"error":null}
                                    """),
                            @ExampleObject(name = "완료 기록 없음", value = """
                                    {"success":true,"data":{"month":"2026-11","completedCount":0,
                                    "estimatedSavings":0,"partialEstimationCount":0,
                                    "unavailableEstimationCount":0},"error":null}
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
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = ACCESS_TOKEN_EXAMPLE)
            )
    )
    @GetMapping("/summary")
    public CommonResponse<CookingSummaryResponse> getSummary(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return CommonResponse.success(cookingSummaryService.getCurrentMonth(user.userId()));
    }

    // 내 닉네임 수정: PATCH /api/users/me
    @Operation(summary = "닉네임 수정", description = """
            - 앞뒤 공백 제거 후 닉네임 변경, 다른 사용자와 중복 허용
            - 성공 후 기존 로그인 상태 유지
            """)
    @ApiResponse(
            responseCode = "200",
            description = "닉네임 수정 완료",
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
                                    "details":{"nickname":"닉네임에는 한글, 영문, 숫자만 사용할 수 있습니다."}}}
                                    """),
                            @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = REQUEST_FORMAT_EXAMPLE)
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
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = ACCESS_TOKEN_EXAMPLE)
            )
    )
    @PatchMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonResponse<Void> updateNickname(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody UserNicknameUpdateRequest request
    ) {
        userService.updateNickname(user.userId(), user.sessionId(), request);
        return CommonResponse.noData();
    }

    // 현재 비밀번호 확인 후 내 비밀번호 변경: PATCH /api/users/me/password
    @Operation(summary = "비밀번호 변경", description = """
            - 현재 비밀번호 확인 후 다른 비밀번호로 변경
            - 성공 시 기존 Access 토큰과 Refresh 토큰 사용 불가, 앱의 토큰 삭제 후 재로그인 필요
            """)
    @ApiResponse(
            responseCode = "200",
            description = "비밀번호 변경 완료",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(value = SUCCESS_EXAMPLE)
            )
    )
    @ApiResponse(
            responseCode = "400",
            description = "입력 또는 요청 형식 오류, 현재 비밀번호 불일치 또는 재사용",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                            @ExampleObject(name = "VALIDATION_ERROR", value = """
                                    {"success":false,"data":null,"error":{"code":"VALIDATION_ERROR",
                                    "message":"요청 값이 올바르지 않습니다.",
                                    "details":{"newPassword":"비밀번호에 영문과 숫자를 포함해 주세요."}}}
                                    """),
                            @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = REQUEST_FORMAT_EXAMPLE),
                            @ExampleObject(name = "AUTH_CURRENT_PASSWORD_MISMATCH", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_CURRENT_PASSWORD_MISMATCH",
                                    "message":"현재 비밀번호가 일치하지 않습니다.","details":null}}
                                    """),
                            @ExampleObject(name = "AUTH_PASSWORD_SAME_AS_CURRENT", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_PASSWORD_SAME_AS_CURRENT",
                                    "message":"현재 비밀번호와 다른 비밀번호를 입력해 주세요.","details":null}}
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
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = ACCESS_TOKEN_EXAMPLE)
            )
    )
    @PatchMapping(value = "/password", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonResponse<Void> changePassword(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody UserPasswordChangeRequest request
    ) {
        userService.changePassword(user.userId(), user.sessionId(), request);
        return CommonResponse.noData();
    }

    // 내 외식 기준 금액 수정: PATCH /api/users/me/dining-out-cost
    @Operation(summary = "외식 기준 금액 수정", description = "성공 후 기존 로그인 상태 유지")
    @ApiResponse(
            responseCode = "200",
            description = "외식 기준 금액 수정 완료",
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
                                    "details":{"diningOutCost":"외식 기준 금액은 정수로 입력해 주세요."}}}
                                    """),
                            @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = REQUEST_FORMAT_EXAMPLE)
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
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = ACCESS_TOKEN_EXAMPLE)
            )
    )
    @PatchMapping(value = "/dining-out-cost", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonResponse<Void> updateDiningOutCost(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody UserDiningOutCostUpdateRequest request
    ) {
        userService.updateDiningOutCost(user.userId(), user.sessionId(), request);
        return CommonResponse.noData();
    }

    // 회원 탈퇴와 계정 및 이용 데이터 삭제: DELETE /api/users/me
    @Operation(summary = "회원 탈퇴", description = """
            - 요청 본문 없이 현재 로그인 계정 탈퇴
            - 계정과 냉장고, 주간 계획, 레시피, 조리 기록 삭제 후 복구 불가
            - 성공 시 기존 Access 토큰과 Refresh 토큰 사용 불가, 앱의 토큰 삭제
            - 응답을 받지 못해 다시 요청한 결과가 401이면 이미 탈퇴한 상태
            - 같은 이메일로 다시 가입 가능
            """)
    @ApiResponse(
            responseCode = "200",
            description = "회원 탈퇴 완료",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(value = SUCCESS_EXAMPLE)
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
    @DeleteMapping
    public CommonResponse<Void> withdraw(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthenticatedUser user
    ) {
        userService.withdraw(user.userId(), user.sessionId());
        return CommonResponse.noData();
    }
}
