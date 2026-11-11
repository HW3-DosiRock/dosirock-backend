package com.dosirock.auth.controller;

import com.dosirock.auth.dto.SignupRequest;
import com.dosirock.auth.service.SignupService;
import com.dosirock.global.response.CommonResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

// 이메일 인증을 완료한 사용자의 회원가입 API
@Tag(name = "회원가입", description = "회원 계정 생성과 필수 약관 동의")
@RestController
@RequestMapping(value = "/api/auth", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class SignupController {

    private static final String SUCCESS_EXAMPLE = """
            {"success":true,"data":null,"error":null}
            """;

    // 회원가입 검증과 계정 및 약관 동의 이력 저장
    private final SignupService signupService;

    // 회원가입 요청: POST /api/auth/signup
    @Operation(summary = "회원가입", description = """
            - 인증 없이 이메일 인증을 완료한 사용자의 회원가입 요청
            - 코드 확인 응답의 signupToken 제출, 확인 성공 후 5분 미만 동안 사용 가능
            - 만 14세 이상 확인과 서비스 이용약관, 개인정보 수집 및 이용 동의 필수
            """)
    @ApiResponse(
            responseCode = "201",
            description = "회원가입 완료",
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
                                    "details":{"serviceTermsAgreed":"서비스 이용약관에 동의해 주세요."}}}
                                    """),
                            @ExampleObject(name = "REQUEST_INVALID_FORMAT", value = """
                                    {"success":false,"data":null,"error":{"code":"REQUEST_INVALID_FORMAT",
                                    "message":"요청 형식이 올바르지 않습니다.","details":null}}
                                    """)
                    }
            )
    )
    @ApiResponse(
            responseCode = "409",
            description = "사용할 수 없는 회원가입 토큰, 동의 문서 버전 불일치 또는 이미 가입된 이메일",
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = {
                            @ExampleObject(name = "AUTH_SIGNUP_TOKEN_INVALID", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_SIGNUP_TOKEN_INVALID",
                                    "message":"이메일 인증을 다시 진행해 주세요.","details":null}}
                                    """),
                            @ExampleObject(name = "AUTH_AGREEMENT_VERSION_MISMATCH", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_AGREEMENT_VERSION_MISMATCH",
                                    "message":"최신 약관을 확인하고 다시 동의해 주세요.","details":null}}
                                    """),
                            @ExampleObject(name = "AUTH_EMAIL_ALREADY_REGISTERED", value = """
                                    {"success":false,"data":null,"error":{"code":"AUTH_EMAIL_ALREADY_REGISTERED",
                                    "message":"이미 가입된 이메일입니다.","details":null}}
                                    """)
                    }
            )
    )
    @PostMapping(value = "/signup", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public CommonResponse<Void> signup(@Valid @RequestBody SignupRequest request) {
        // 입력 검증을 통과한 요청으로 회원가입 처리
        signupService.signup(request);
        // 가입 완료의 공통 성공 응답 반환 (data 없음)
        return CommonResponse.noData();
    }
}
