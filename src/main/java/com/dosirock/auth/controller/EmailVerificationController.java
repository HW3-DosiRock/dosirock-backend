package com.dosirock.auth.controller;

import com.dosirock.auth.domain.VerificationPurpose;
import com.dosirock.auth.dto.EmailVerificationConfirmRequest;
import com.dosirock.auth.dto.EmailVerificationConfirmResponse;
import com.dosirock.auth.dto.EmailVerificationSendRequest;
import com.dosirock.auth.service.EmailVerificationService;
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

// 회원가입과 비밀번호 재설정의 이메일 인증 코드 발송과 확인 API
@Tag(name = "이메일 인증", description = "회원가입과 비밀번호 재설정의 인증 코드 발송과 확인")
@RestController
@RequestMapping(value = "/api/auth/email-verifications", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class EmailVerificationController {

    private static final String SUCCESS_EXAMPLE = """
            {"success":true,"data":null,"error":null}
            """;
    private static final String CONFIRM_SUCCESS_EXAMPLE = """
            {"success":true,"data":{"signupToken":"c7fO7eMZdRsHvJtUOMftRYEDpk_GYLyYvLFrJKn-tHo"},"error":null}
            """;
    private static final String INVALID_EMAIL_EXAMPLE = """
            {"success":false,"data":null,"error":{"code":"VALIDATION_ERROR",
            "message":"요청 값이 올바르지 않습니다.","details":{"email":"올바른 이메일 주소를 입력해 주세요."}}}
            """;
    private static final String INVALID_FORMAT_EXAMPLE = """
            {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT",
            "message":"요청 형식이 올바르지 않습니다.","details":null}}
            """;

    private final EmailVerificationService emailVerificationService;

    // 인증 코드 발송 요청: POST /api/auth/email-verifications
    @Operation(summary = "이메일 인증 코드 발송", description = """
            - 인증 없이 SIGNUP 또는 PASSWORD_RESET 인증 코드 발송
            - 발송 성공 후 60초부터 재발송 가능, 재발송 성공 시 이전 코드 무효화
            - PASSWORD_RESET은 미가입 이메일이나 재발송 대기 중에도 메일 없이 같은 성공 응답 반환
            """)
    @ApiResponse(
            responseCode = "200",
            description = "인증 코드 발송 요청 처리 완료, 재설정은 발송 생략 시에도 같은 응답",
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
                            @ExampleObject(name = "VALIDATION_ERROR", value = INVALID_EMAIL_EXAMPLE),
                            @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = INVALID_FORMAT_EXAMPLE)
                    }
            )
    )
    @ApiResponse(
            responseCode = "409",
            description = "SIGNUP 요청의 이미 가입된 이메일",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "AUTH_EMAIL_ALREADY_REGISTERED", value = """
                            {"success":false,"data":null,"error":{"code":"AUTH_EMAIL_ALREADY_REGISTERED",
                            "message":"이미 가입된 이메일입니다.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "429",
            description = "SIGNUP 요청의 60초 재발송 대기시간 미경과",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "AUTH_VERIFICATION_RESEND_TOO_SOON", value = """
                            {"success":false,"data":null,"error":{"code":"AUTH_VERIFICATION_RESEND_TOO_SOON",
                            "message":"인증 코드는 잠시 후 다시 요청할 수 있습니다.","details":null}}
                            """)
            )
    )
    @ApiResponse(
            responseCode = "500",
            description = "인증 메일 발송 등 서버 오류",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "INTERNAL_SERVER_ERROR", value = """
                            {"success":false,"data":null,"error":{"code":"INTERNAL_SERVER_ERROR",
                            "message":"서버 오류가 발생했습니다.","details":null}}
                            """)
            )
    )
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonResponse<Void> send(@Valid @RequestBody EmailVerificationSendRequest request) {
        // DTO에서 허용한 인증 목적을 enum으로 변환해 목적별 발송 정책 적용
        emailVerificationService.sendVerificationCode(
                request.email(),
                VerificationPurpose.valueOf(request.purpose())
        );
        return CommonResponse.noData();
    }

    // 인증 코드 확인: POST /api/auth/email-verifications/confirm
    @Operation(summary = "이메일 인증 코드 확인", description = """
            - 인증 없이 발송된 이메일 인증 코드 확인
            - 발송 후 5분 미만의 최신 코드 확인, SIGNUP은 회원가입 토큰 반환
            - PASSWORD_RESET은 data: null 반환, 확인 후에도 최초 코드 만료 시각 유지
            - 다섯 번째 불일치 직후 해당 코드 차단, 만료 또는 차단 시 새 코드 요청
            """)
    @ApiResponse(
            responseCode = "200",
            description = "이메일 인증 완료, SIGNUP은 회원가입 토큰 포함, PASSWORD_RESET은 data: null",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = {
                            @ExampleObject(name = "SIGNUP", value = CONFIRM_SUCCESS_EXAMPLE),
                            @ExampleObject(name = "PASSWORD_RESET", value = SUCCESS_EXAMPLE)
                    }
            )
    )
    @ApiResponse(
            responseCode = "400",
            description = "요청 오류 또는 인증 코드 불일치",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                            @ExampleObject(name = "VALIDATION_ERROR", value = INVALID_EMAIL_EXAMPLE),
                            @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = INVALID_FORMAT_EXAMPLE),
                            @ExampleObject(name = "AUTH_VERIFICATION_CODE_MISMATCH", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_VERIFICATION_CODE_MISMATCH",
                                    "message":"인증 코드가 일치하지 않습니다.","details":null}}
                                    """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "409",
            description = "확인할 수 없는 인증 코드",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                            @ExampleObject(name = "AUTH_VERIFICATION_NOT_FOUND", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_VERIFICATION_NOT_FOUND",
                                    "message":"인증 코드를 먼저 요청해 주세요.","details":null}}
                                    """),
                            @ExampleObject(name = "AUTH_VERIFICATION_ALREADY_USED", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_VERIFICATION_ALREADY_USED",
                                    "message":"이미 사용된 인증 코드입니다.","details":null}}
                                    """),
                            @ExampleObject(name = "AUTH_VERIFICATION_EXPIRED", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_VERIFICATION_EXPIRED",
                                    "message":"인증 코드가 만료되었습니다. 새 코드를 요청해 주세요.","details":null}}
                                    """),
                            @ExampleObject(name = "AUTH_VERIFICATION_ATTEMPT_LIMIT_REACHED", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_VERIFICATION_ATTEMPT_LIMIT_REACHED",
                                    "message":"인증 시도 횟수를 초과했습니다. 새 코드를 요청해 주세요.","details":null}}
                                    """)
                    }
            )
    )
    @PostMapping(value = "/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonResponse<EmailVerificationConfirmResponse> confirm(
            @Valid @RequestBody EmailVerificationConfirmRequest request
    ) {
        // 목적별 코드 확인, 회원가입 확인에 성공한 경우에만 회원가입 토큰 수신
        String signupToken = emailVerificationService.confirmCode(
                request.email(),
                VerificationPurpose.valueOf(request.purpose()),
                request.code()
        );
        // 회원가입은 data.signupToken 포함, 비밀번호 재설정은 data 자체를 null로 반환
        return CommonResponse.success(
                        signupToken == null ? null : new EmailVerificationConfirmResponse(signupToken)
                );
    }
}
