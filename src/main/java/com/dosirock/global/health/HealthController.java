package com.dosirock.global.health;

import com.dosirock.global.response.CommonResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

// 애플리케이션의 HTTP 응답 가능 여부 확인
@Tag(name = "헬스 체크", description = "백엔드 HTTP 응답 가능 여부 확인")
@RestController
public class HealthController {

    // 헬스체크 (백엔드 HTTP 응답 가능 여부 확인): GET /api/health
    @Operation(summary = "헬스 체크", description = "인증 없이 백엔드의 HTTP 응답 가능 여부 확인")
    @ApiResponse(
            responseCode = "200",
            description = "헬스 체크 성공",
            useReturnTypeSchema = true,
            content = @Content(
                    mediaType = MediaType.APPLICATION_JSON_VALUE,
                    examples = @ExampleObject(value = """
                            {"success":true,"data":{"status":"UP"},"error":null}
                            """)
            )
    )
    @GetMapping(value = "/api/health", produces = MediaType.APPLICATION_JSON_VALUE)
    public CommonResponse<HealthResponse> health() {
        return CommonResponse.success(new HealthResponse("UP"));
    }
}
