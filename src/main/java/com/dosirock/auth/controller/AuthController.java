package com.dosirock.auth.controller;

import com.dosirock.auth.dto.LoginRequest;
import com.dosirock.auth.dto.TokenRefreshRequest;
import com.dosirock.auth.dto.TokenResponse;
import com.dosirock.auth.service.AuthService;
import com.dosirock.global.response.CommonResponse;
import com.dosirock.global.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// 로그인, 토큰 재발급과 현재 로그인 세션 종료 API
@Tag(name = "로그인/로그아웃", description = "이메일 로그인, 토큰 재발급과 로그인 세션 종료")
@RestController
@RequestMapping(value = "/api/auth", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class AuthController {

    // 로그인과 재발급 성공의 토큰 응답 예시
    private static final String TOKEN_SUCCESS_EXAMPLE = """
            {"success":true,"data":{
            "accessToken":"eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.signature",
            "refreshToken":"tP6Gv7ZpO8h2Xr3yN4w5Q6s7U8v9W0x1Y2z3A4b5C6D"},"error":null}
            """;

    // 로그인 인증과 토큰 발급, 요청한 세션의 로그아웃 처리
    private final AuthService authService;

    // 로그인 요청: POST /api/auth/login
    @Operation(summary = "로그인", description = """
            - 인증 없이 가입한 이메일과 비밀번호로 로그인
            - Access 토큰 30분, Refresh 토큰 7일 유효
            - 로그인 성공 시 이전 로그인 세션 종료
            """)
    @ApiResponse(
            responseCode = "200",
            description = "로그인 성공",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(value = TOKEN_SUCCESS_EXAMPLE)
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
                                    "details":{"password":"비밀번호는 8자 이상 20자 이하여야 합니다."}}}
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
            description = "미가입 이메일 또는 비밀번호 불일치",
            headers = @Header(
                    name = HttpHeaders.WWW_AUTHENTICATE,
                    description = "Bearer 인증 안내",
                    schema = @Schema(type = "string", example = "Bearer")
            ),
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "AUTH_LOGIN_FAILED", value = """
                            {"success":false,"data":null,"error":{"code":"AUTH_LOGIN_FAILED",
                            "message":"이메일 또는 비밀번호가 올바르지 않습니다.","details":null}}
                            """)
            )
    )
    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonResponse<TokenResponse> login(@Valid @RequestBody LoginRequest request) {
        // 이메일과 비밀번호 인증 후 발급된 Access 토큰과 Refresh 토큰 반환
        return CommonResponse.success(authService.login(request));
    }

    // 현재 Refresh 토큰을 사용한 토큰 재발급 요청: POST /api/auth/refresh
    @Operation(summary = "토큰 재발급", description = """
            - Access 토큰 인증 없이 현재 Refresh 토큰으로 재발급
            - 성공 시 이전 Refresh 토큰 사용 불가, 같은 세션의 기존 Access 토큰은 만료 전까지 유효
            - 새 Access 토큰 30분, Refresh 토큰 7일 유효
            """)
    @ApiResponse(
            responseCode = "200",
            description = "토큰 재발급 성공",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(value = TOKEN_SUCCESS_EXAMPLE)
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
                                    "details":{"refreshToken":"Refresh 토큰 형식이 올바르지 않습니다."}}}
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
            description = "만료되거나 사용할 수 없는 Refresh 토큰",
            headers = @Header(
                    name = HttpHeaders.WWW_AUTHENTICATE,
                    description = "Bearer 인증 안내",
                    schema = @Schema(type = "string", example = "Bearer")
            ),
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = CommonResponse.class),
                    examples = @ExampleObject(name = "AUTH_REFRESH_TOKEN_INVALID", value = """
                            {"success":false,"data":null,"error":{"code":"AUTH_REFRESH_TOKEN_INVALID",
                            "message":"로그인이 만료되었습니다. 다시 로그인해 주세요.","details":null}}
                            """)
            )
    )
    @PostMapping(value = "/refresh", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonResponse<TokenResponse> refresh(@Valid @RequestBody TokenRefreshRequest request) {
        // 현재 Refresh 토큰 검증 후 같은 로그인 세션의 Access 토큰과 Refresh 토큰 반환
        return CommonResponse.success(authService.refresh(request.refreshToken()));
    }

    // 현재 로그인 세션의 로그아웃 요청: POST /api/auth/logout
    @Operation(summary = "로그아웃", description = """
            - Access 토큰으로 인증한 현재 세션 종료
            - 해당 세션의 Access 토큰과 Refresh 토큰 사용 차단, 계정과 이용 데이터 유지
            """)
    @ApiResponse(
            responseCode = "200",
            description = "로그아웃 완료",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(value = """
                            {"success":true,"data":null,"error":null}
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
                    examples = @ExampleObject(name = "AUTH_ACCESS_TOKEN_INVALID", value = """
                            {"success":false,"data":null,"error":{"code":"AUTH_ACCESS_TOKEN_INVALID",
                            "message":"인증이 필요합니다. 다시 로그인해 주세요.","details":null}}
                            """)
            )
    )
    @SecurityRequirement(name = "bearerAuth") // Swagger 인증 필요 표시, 실제 접근 제어는 SecurityConfig에서 수행
    @PostMapping("/logout")
    // @AuthenticationPrincipal: JWT 필터가 등록한 인증 사용자 정보를 user 매개변수로 전달
    public CommonResponse<Void> logout(@AuthenticationPrincipal AuthenticatedUser user) {
        // 요청의 사용자 ID와 세션 식별자로 해당 세션만 종료
        authService.logout(user.userId(), user.sessionId());
        return CommonResponse.noData();
    }
}
