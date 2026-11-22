package com.dosirock.external.ai;

import com.dosirock.external.ai.config.OpenAiProperties;
import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.external.ai.dto.OpenAiResponse;
import com.dosirock.external.ai.dto.OpenAiResponse.TokenUsage;
import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.external.ai.exception.AiGenerationException.Reason;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

// Responses API 단일 호출과 출력 및 실패 정보 변환
@Component
public class OpenAiClient {

    // 재시도로 복구되지 않는 결제 및 이용 한도 오류
    private static final Set<String> QUOTA_ERRORS = Set.of(
            "credit_balance_exhausted",
            "insufficient_quota",
            "organization_spend_limit_exceeded",
            "project_spend_limit_exceeded",
            "organization_usage_limit_exceeded"
    );

    // 호출별 Client 생성에 사용할 기본 HTTP 설정
    private final RestClient baseClient;
    // 요청 사이에 재사용할 HTTP 연결 자원
    private final HttpClient httpClient;
    // 요청 본문의 전송 작업 실행
    private final Executor requestExecutor;
    // 실제 호출 시 확인할 인증키와 모델
    private final OpenAiProperties properties;
    // AI 서버의 응답과 생성 결과 JSON 해석
    private final ObjectMapper objectMapper;
    // HTTP 날짜형 재시도 안내의 남은 시간 계산
    private final Clock clock;

    // 생성자: OpenAI 전용 통신 자원과 설정 및 JSON 변환 객체 연결
    public OpenAiClient(
            @Qualifier("openAiRestClient") RestClient baseClient,
            @Qualifier("openAiHttpClient") HttpClient httpClient,
            @Qualifier("openAiRequestExecutor") Executor requestExecutor,
            OpenAiProperties properties,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.baseClient = baseClient;
        this.httpClient = httpClient;
        this.requestExecutor = requestExecutor;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    // 전달받은 제한시간 안에서 구조화된 응답 1회 생성, 재시도는 AiGenerationService 담당
    public OpenAiResponse generate(OpenAiRequest request, Duration timeout) {
        // 시스템 시각 변경에 영향받지 않도록 경과시간은 Clock이 아닌 nanoTime으로 측정
        long startedAt = System.nanoTime();
        validateRequest(request, timeout);
        long timeoutNanos;
        try {
            timeoutNanos = timeout.toNanos();
        } catch (ArithmeticException exception) {
            // 나노초 범위를 넘는 제한시간은 외부 호출 전에 입력 오류로 처리
            throw new AiGenerationException(Reason.INVALID_REQUEST);
        }

        // Responses API 요청 본문: 지침과 입력, 응답 저장 금지와 구조화된 출력 형식
        Map<String, Object> payload = Map.of(
                "model", properties.model(),
                "instructions", request.instructions(),
                "input", request.input(),
                "store", false,
                "text", Map.of("format", Map.of(
                        "type", "json_schema",
                        "name", request.schemaName(),
                        "strict", true,
                        "schema", request.schema()
                ))
        );
        long remaining = timeoutNanos - (System.nanoTime() - startedAt);
        if (remaining <= 0) {
            throw new AiGenerationException(Reason.TIMEOUT);
        }
        // JdkClientHttpRequestFactory: RestClient가 실제 HTTP 요청을 만들 때 쓰는 요청 생성기
        // Java 기본 HttpClient와 본문 전송 Executor로 전송하며 응답 제한시간 지정
        // 연결 자원은 공유하고 제한시간을 가진 팩토리(요청 생성기)와 Client만 호출별 생성
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient, requestExecutor);
        // 팩토리(요청 생성기) 내부의 밀리초 변환으로 제한시간이 조기에 만료되지 않도록 올림
        long remainingMillis = (remaining - 1) / 1_000_000 + 1;
        factory.setReadTimeout(Duration.ofMillis(remainingMillis));
        RestClient client = baseClient.mutate().requestFactory(factory).build();

        try {
            OpenAiResponse result = client.post()
                    .uri("/v1/responses")
                    .headers(headers -> headers.setBearerAuth(properties.apiKey()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    // 성공과 실패 본문을 같은 방식으로 읽기 위해 기본 오류 처리 대신 exchange 사용
                    .exchange((httpRequest, response) -> {
                        String body = StreamUtils.copyToString(response.getBody(), StandardCharsets.UTF_8);
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw httpFailure(response.getStatusCode().value(), response.getHeaders(), body);
                        }
                        return readResponse(body);
                    });
            // 본문 수신과 변환까지 마친 시점이 전체 제한을 넘으면 성공으로 처리하지 않음
            if (System.nanoTime() - startedAt >= timeoutNanos) {
                throw new AiGenerationException(Reason.TIMEOUT);
            }
            return result;
        } catch (ResourceAccessException exception) {
            // ResourceAccessException: 연결과 수신 단계의 입출력 오류, 중단과 시간 초과를 먼저 구분
            if (Thread.currentThread().isInterrupted()) {
                throw new AiGenerationException(Reason.INTERRUPTED);
            }
            if (System.nanoTime() - startedAt >= timeoutNanos
                    || hasCause(exception, HttpTimeoutException.class)
                    || hasCause(exception, SocketTimeoutException.class)) {
                throw new AiGenerationException(Reason.TIMEOUT);
            }
            if (hasCause(exception, RejectedExecutionException.class)) {
                throw new AiGenerationException(Reason.LOCAL_CAPACITY);
            }
            throw new AiGenerationException(Reason.NETWORK_ERROR);
        } catch (RejectedExecutionException exception) {
            throw new AiGenerationException(Reason.LOCAL_CAPACITY);
        }
    }

    // 앱 시작과 구분하는 실제 호출 설정 및 입력 검증
    private void validateRequest(OpenAiRequest request, Duration timeout) {
        // 운영자가 환경변수로 채우는 값, 빈 값으로도 앱이 시작되므로 호출 직전에 확인
        if (!StringUtils.hasText(properties.apiKey()) || !StringUtils.hasText(properties.model())) {
            throw new AiGenerationException(Reason.CONFIGURATION);
        }
        // 인자로 받은 값, 설정 문제와 구분해 다른 원인으로 거부
        if (request == null || !StringUtils.hasText(request.instructions())
                || !StringUtils.hasText(request.input()) || !StringUtils.hasText(request.schemaName())
                || request.schema() == null || !request.schema().isObject()
                || timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new AiGenerationException(Reason.INVALID_REQUEST);
        }
    }

    // 정상 완료 출력과 제공된 사용량 추출, 주간 계획 규칙 검증은 AiMealPlanValidationService 담당
    private OpenAiResponse readResponse(String body) {
        JsonNode root = readJson(body);
        JsonNode output = root.path("output");

        // 거절은 completed 응답에도 담겨 오므로 status 판정보다 먼저 확인
        if (output.isArray()) {
            for (JsonNode item : output) {
                for (JsonNode content : item.path("content")) {
                    if ("refusal".equals(content.path("type").asString(""))) {
                        throw new AiGenerationException(Reason.REFUSAL);
                    }
                }
            }
        }

        if ("incomplete".equals(root.path("status").asString(""))) {
            String reason = root.path("incomplete_details").path("reason").asString(null);
            // 출력 상한과 필터 중단은 같은 요청의 재전송으로 복구하지 않으므로 사유만 보존
            throw new AiGenerationException(
                    Reason.INCOMPLETE,
                    null,
                    StringUtils.hasText(reason) ? reason : null
            );
        }
        // failed는 error의 code와 type으로 재시도 가능 여부를 다시 판정
        if ("failed".equals(root.path("status").asString(""))) {
            throw providerFailure(root.path("error"), Reason.INVALID_RESPONSE, null);
        }
        // in_progress 등 완료 전 상태는 사용하지 않음
        if (!"completed".equals(root.path("status").asString("")) || !output.isArray()) {
            throw new AiGenerationException(Reason.INVALID_RESPONSE);
        }

        // output에 reasoning 등이 섞여 오고 출력이 조각으로 나뉘어 올 수 있어 message의 output_text만 이어 붙임
        StringBuilder text = new StringBuilder();
        for (JsonNode item : output) {
            if ("message".equals(item.path("type").asString(""))) {
                for (JsonNode content : item.path("content")) {
                    if ("output_text".equals(content.path("type").asString(""))
                            && content.path("text").isString()) {
                        text.append(content.path("text").asString(""));
                    }
                }
            }
        }
        // model은 검증 기록과 비용 근거라 누락 시 거부
        if (text.isEmpty() || !readJson(text.toString()).isObject()
                || !root.path("model").isString() || root.path("model").asString("").isBlank()) {
            throw new AiGenerationException(Reason.INVALID_RESPONSE);
        }
        JsonNode usage = root.path("usage");
        TokenUsage tokenUsage = usage.isObject() ? new TokenUsage(
                tokenCount(usage.path("input_tokens")),
                tokenCount(usage.path("input_tokens_details").path("cached_tokens")),
                tokenCount(usage.path("output_tokens")),
                tokenCount(usage.path("total_tokens"))
        ) : null;
        return new OpenAiResponse(text.toString(), root.path("model").asString(""), tokenUsage);
    }

    // 제공자 원문을 예외에 포함하지 않는 JSON 해석
    private JsonNode readJson(String body) {
        try {
            JsonNode node = objectMapper.readTree(body);
            // 해석에 성공해도 null이 돌아오는 입력이 있어 반환값을 함께 확인
            if (node == null) {
                throw new AiGenerationException(Reason.INVALID_RESPONSE);
            }
            return node;
        } catch (JacksonException exception) {
            // 원인 예외와 제공자 본문을 담지 않아 인증키와 응답 원문이 로그로 흐르지 않게 함
            throw new AiGenerationException(Reason.INVALID_RESPONSE);
        }
    }

    // 토큰 사용량의 정수 및 범위 확인, 미제공 값은 null 유지
    private Long tokenCount(JsonNode value) {
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        // 정수가 아니거나 Long 범위를 넘는 값은 반올림하거나 자르지 않고 거부
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) {
            throw new AiGenerationException(Reason.INVALID_RESPONSE);
        }
        return value.longValue();
    }

    // HTTP 상태와 제공자 오류를 이용한 재시도 가능 여부 구분
    private AiGenerationException httpFailure(int status, HttpHeaders headers, String body) {
        Duration retryAfter = retryAfter(headers.getFirst(HttpHeaders.RETRY_AFTER));
        // 인증 오류는 본문 코드로 덮지 않고 바로 확정
        if (status == 401 || status == 403) {
            return new AiGenerationException(Reason.AUTHENTICATION);
        }
        // 본문에서 아는 코드를 찾지 못했을 때 사용할 상태별 기본 원인
        Reason fallback = switch (status) {
            case 408, 504 -> Reason.TIMEOUT;
            case 429 -> Reason.RATE_LIMITED;
            case 500, 502, 503 -> Reason.SERVER_ERROR;
            default -> Reason.INVALID_REQUEST;
        };
        try {
            return providerFailure(readJson(body).path("error"), fallback, retryAfter);
        } catch (AiGenerationException exception) {
            // JSON이 아닌 장애 응답에서도 HTTP 상태에 따른 실패 정보 유지
            return new AiGenerationException(fallback, retryAfter);
        }
    }

    // 결제 오류의 재시도 방지와 정상 응답 안의 제공자 실패 정보 구분
    private AiGenerationException providerFailure(JsonNode error, Reason fallback, Duration retryAfter) {
        // 같은 오류가 code와 type 중 어느 쪽에 담겨 오는지 달라 둘 다 확인
        String code = error.path("code").asString("");
        String type = error.path("type").asString("");
        // 크레딧 소진도 429로 오므로 요청 한도보다 먼저 판정
        if (QUOTA_ERRORS.contains(code) || QUOTA_ERRORS.contains(type)) {
            return new AiGenerationException(Reason.QUOTA_EXCEEDED);
        }
        if ("rate_limit_exceeded".equals(code) || "rate_limit_error".equals(type)
                || "slow_down".equals(code)) {
            return new AiGenerationException(Reason.RATE_LIMITED, retryAfter);
        }
        if ("server_error".equals(code) || "server_is_overloaded".equals(code)
                || "service_unavailable_error".equals(type)) {
            return new AiGenerationException(Reason.SERVER_ERROR, retryAfter);
        }
        return new AiGenerationException(fallback, retryAfter);
    }

    // Retry-After의 초 단위와 HTTP 날짜 해석, 잘못된 안내는 미제공 처리
    private Duration retryAfter(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            long seconds = Long.parseLong(value.trim());
            return seconds >= 0 ? Duration.ofSeconds(seconds) : null;
        } catch (NumberFormatException exception) {
            // 초 단위가 아니면 HTTP 날짜 형식으로 다시 해석하고 이미 지난 시각은 즉시 재시도로 처리
            try {
                Duration delay = Duration.between(
                        clock.instant(),
                        ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
                );
                return delay.isNegative() ? Duration.ZERO : delay;
            } catch (DateTimeParseException invalidDate) {
                return null;
            }
        }
    }

    // 통신 계층으로 전달된 시간 초과와 전송 작업 거부 원인 확인
    private boolean hasCause(Throwable exception, Class<? extends Throwable> type) {
        // 시간 초과가 ResourceAccessException 안에 감싸여 오므로 원인 사슬을 끝까지 확인
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }
}
