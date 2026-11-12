package com.dosirock.auth.controller;

import com.dosirock.auth.dto.PasswordResetRequest;
import com.dosirock.auth.service.PasswordResetService;
import com.dosirock.global.response.CommonResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// 이메일 인증 코드로 본인을 확인한 사용자의 비밀번호 재설정 API
@Tag(name = "비밀번호 재설정", description = "이메일 인증을 통한 비밀번호 변경")
@RestController
@RequestMapping(value = "/api/auth", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class PasswordResetController {

    private static final String SUCCESS_EXAMPLE = """
            {"success":true,"data":null,"error":null}
            """;

    // 재설정 코드 재검증과 비밀번호 변경, 인증 이력 및 로그인 세션 삭제
    private final PasswordResetService passwordResetService;

    // 비밀번호 재설정 요청: POST /api/auth/password-reset
    @Operation(summary = "비밀번호 재설정", description = """
            - 인증 없이 PASSWORD_RESET 코드 확인 후 새 비밀번호 설정
            - 최초 발송 후 5분 미만의 코드 제출, 확인 후에도 유효기간 연장 없음
            - 성공 시 기존 로그인 세션 종료, 새 비밀번호로 로그인 필요
            """)
    @ApiResponse(
            responseCode = "200",
            description = "비밀번호 재설정 완료",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(value = SUCCESS_EXAMPLE)
            )
    )
    @ApiResponse(
            responseCode = "400",
            description = "입력 또는 요청 형식 오류, 코드 불일치 또는 현재 비밀번호 재사용",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                            @ExampleObject(name = "VALIDATION_ERROR", value = """
                                    {"success":false,"data":null,"error":{"code":"VALIDATION_ERROR",
                                    "message":"요청 값이 올바르지 않습니다.",
                                    "details":{"newPassword":"비밀번호에 영문과 숫자를 포함해 주세요."}}}
                                    """),
                            @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = """
                                    {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT",
                                    "message":"요청 형식이 올바르지 않습니다.","details":null}}
                                    """),
                            @ExampleObject(name = "AUTH_VERIFICATION_CODE_MISMATCH", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_VERIFICATION_CODE_MISMATCH",
                                    "message":"인증 코드가 일치하지 않습니다.","details":null}}
                                    """),
                            @ExampleObject(name = "AUTH_PASSWORD_SAME_AS_CURRENT", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_PASSWORD_SAME_AS_CURRENT",
                                    "message":"현재 비밀번호와 다른 비밀번호를 입력해 주세요.","details":null}}
                                    """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "409",
            description = "발송 내역 없음, 인증 미완료, 코드 만료 또는 시도 횟수 초과",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                            @ExampleObject(name = "AUTH_VERIFICATION_NOT_FOUND", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_VERIFICATION_NOT_FOUND",
                                    "message":"인증 코드를 먼저 요청해 주세요.","details":null}}
                                    """),
                            @ExampleObject(name = "AUTH_VERIFICATION_NOT_CONFIRMED", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_VERIFICATION_NOT_CONFIRMED",
                                    "message":"이메일 인증을 먼저 완료해 주세요.","details":null}}
                                    """),
                            @ExampleObject(name = "AUTH_VERIFICATION_EXPIRED", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_VERIFICATION_EXPIRED",
                                    "message":"인증 코드가 만료되었습니다. 새 코드를 요청해 주세요.","details":null}}
                                    """),
                            @ExampleObject(name = "AUTH_VERIFICATION_ATTEMPT_LIMIT_REACHED", value = """
                                    {"success":false,"data":null,
                                    "error":{"code":"AUTH_VERIFICATION_ATTEMPT_LIMIT_REACHED",
                                    "message":"인증 시도 횟수를 초과했습니다. 새 코드를 요청해 주세요.","details":null}}
                                    """)
                    }
            )
    )
    @PostMapping(value = "/password-reset", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonResponse<Void> resetPassword(@Valid @RequestBody PasswordResetRequest request) {
        // 입력 검증을 통과한 요청으로 비밀번호 변경과 기존 로그인 세션 종료
        passwordResetService.resetPassword(request);
        // 재설정 완료의 공통 성공 응답 반환 (data 없음)
        return CommonResponse.noData();
    }
}
