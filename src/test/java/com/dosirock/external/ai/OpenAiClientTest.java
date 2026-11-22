package com.dosirock.external.ai;

import com.dosirock.external.ai.config.OpenAiConfig;
import com.dosirock.external.ai.config.OpenAiProperties;
import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.external.ai.dto.OpenAiResponse;
import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.external.ai.exception.AiGenerationException.Reason;
import com.dosirock.global.config.TimeConfig;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// 로컬 HTTP 서버를 이용한 OpenAI 단일 호출과 오류 및 요청별 제한시간 검증
class OpenAiClientTest {

    private static final String API_KEY = "local-test-key";
    private static final String MODEL = "test-model";
    private static final Instant NOW = Instant.parse("2026-11-19T00:00:00Z");
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final String SUCCESS = """
            {
              "status": "completed",
              "model": "test-model-snapshot",
              "output": [
                {"type": "reasoning", "summary": []},
                {"type": "message", "content": [{"type": "output_text", "text": "{\\\"days\\\":[]}"}]}
              ],
              "usage": {
                "input_tokens": 100,
                "input_tokens_details": {"cached_tokens": 40},
                "output_tokens": 20,
                "total_tokens": 120
              }
            }
            """;

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final AtomicInteger requestCount = new AtomicInteger();
    private final BlockingQueue<CapturedRequest> requests = new LinkedBlockingQueue<>();

    private HttpServer server;
    private ExecutorService serverExecutor;
    private ExecutorService clientExecutor;
    private HttpClient httpClient;
    private RestClient baseClient;
    private OpenAiClient client;
    private volatile HttpHandler handler;

    // 실제 API와 분리한 임의 포트 서버 및 공유 Client 자원 준비
    @BeforeEach
    void 호출_환경_준비() throws IOException {
        serverExecutor = Executors.newCachedThreadPool();
        clientExecutor = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(serverExecutor);
        handler = exchange -> 응답(exchange, 200, SUCCESS);
        server.createContext("/v1/responses", exchange -> {
            requestCount.incrementAndGet();
            requests.add(new CapturedRequest(
                    exchange.getRequestMethod(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    mapper.readTree(exchange.getRequestBody().readAllBytes())
            ));
            handler.handle(exchange);
        });
        server.start();
        httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        baseClient = RestClient.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).build();
        client = 호출_객체(new OpenAiProperties(API_KEY, MODEL));
    }

    // 시간 초과 후 남은 서버 처리와 실행 스레드 정리
    @AfterEach
    void 호출_환경_정리() {
        server.stop(0);
        serverExecutor.shutdownNow();
        clientExecutor.shutdownNow();
    }

    // Spring Boot Builder와 기본 Executor의 자동 구성 및 빈 인증 설정의 앱 시작 확인
    @Test
    @DisplayName("인증키와 모델 없는 OpenAI 설정의 앱 시작")
    void 인증키와_모델_없는_OpenAI_설정의_앱_시작() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        JacksonAutoConfiguration.class,
                        HttpMessageConvertersAutoConfiguration.class,
                        TaskExecutionAutoConfiguration.class,
                        RestClientAutoConfiguration.class
                ))
                .withUserConfiguration(OpenAiTestConfig.class)
                .withPropertyValues("openai.api-key=", "openai.model=")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(OpenAiClient.class);
                    assertThat(context).hasSingleBean(RestClient.Builder.class);
                    assertThat(context).hasBean("applicationTaskExecutor");
                    assertThat(context.getBean(OpenAiProperties.class).apiKey()).isEmpty();
                    assertThat(context.getBean(OpenAiProperties.class).model()).isEmpty();
                });
        assertThat(requestCount).hasValue(0);
    }

    // 인증 헤더와 구조화된 출력 설정 및 원문 JSON과 사용량 추출 확인
    @Test
    @DisplayName("구조화된 단일 요청과 응답 및 사용량 반환")
    void 구조화된_단일_요청과_응답_및_사용량_반환() throws InterruptedException {
        OpenAiResponse response = client.generate(요청(), TIMEOUT);

        CapturedRequest captured = requests.poll(1, TimeUnit.SECONDS);
        assertThat(captured).isNotNull();
        assertThat(captured.method()).isEqualTo("POST");
        assertThat(captured.authorization()).isEqualTo("Bearer " + API_KEY);
        assertThat(captured.contentType()).startsWith("application/json");
        JsonNode body = captured.body();
        assertThat(body.path("model").asString("")).isEqualTo(MODEL);
        assertThat(body.path("instructions").asString("")).isEqualTo("정해진 JSON 형식으로 응답");
        assertThat(body.path("input").asString("")).isEqualTo("{\"ingredients\":[]}");
        assertThat(body.path("store").asBoolean()).isFalse();
        JsonNode format = body.path("text")
                .path("format");
        assertThat(format.path("type").asString("")).isEqualTo("json_schema");
        assertThat(format.path("name").asString("")).isEqualTo("test_plan");
        assertThat(format.path("strict").asBoolean()).isTrue();
        assertThat(format.path("schema")).isEqualTo(요청().schema());
        assertThat(response.outputJson()).isEqualTo("{\"days\":[]}");
        assertThat(response.model()).isEqualTo("test-model-snapshot");
        assertThat(response.usage()).isEqualTo(new OpenAiResponse.TokenUsage(100L, 40L, 20L, 120L));
        assertThat(requestCount).hasValue(1);
    }

    // 설정 누락 시 앱 시작 허용과 실제 호출 전 거부 구분
    @ParameterizedTest
    @CsvSource(value = {
            "NULL,test-model", "'',test-model", "' ',test-model", "local-test-key,NULL", "local-test-key,''"
    }, nullValues = "NULL")
    @DisplayName("인증키 또는 모델 누락의 외부 호출 전 거부")
    void 인증키_또는_모델_누락의_외부_호출_전_거부(String apiKey, String model) {
        AiGenerationException exception = catchThrowableOfType(
                AiGenerationException.class,
                () -> 호출_객체(new OpenAiProperties(apiKey, model)).generate(요청(), TIMEOUT)
        );

        assertThat(exception.getReason()).isEqualTo(Reason.CONFIGURATION);
        assertThat(exception.isRetryable()).isFalse();
        assertThat(requestCount).hasValue(0);
    }

    // 설정 객체 문자열에 인증키 원문 미포함 확인
    @Test
    @DisplayName("설정 객체의 인증키 원문 비노출")
    void 설정_객체의_인증키_원문_비노출() {
        assertThat(new OpenAiProperties(API_KEY, MODEL).toString()).doesNotContain(API_KEY);
    }

    // 0초의 무제한 전환과 음수 및 미제공 제한시간 거부 확인
    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    @DisplayName("0 이하 제한시간의 외부 호출 전 거부")
    void 영_이하_제한시간의_외부_호출_전_거부(long milliseconds) {
        assertThatThrownBy(() -> client.generate(요청(), Duration.ofMillis(milliseconds)))
                .isInstanceOfSatisfying(AiGenerationException.class,
                        exception -> assertThat(exception.getReason()).isEqualTo(Reason.INVALID_REQUEST));
        assertThat(requestCount).hasValue(0);
    }

    // 제한시간 누락과 정상 범위를 벗어난 입력 거부 확인
    @Test
    @DisplayName("호출 입력과 제한시간 누락 및 범위 초과 거부")
    void 호출_입력과_제한시간_누락_및_범위_초과_거부() {
        assertThatThrownBy(() -> client.generate(null, TIMEOUT)).isInstanceOf(AiGenerationException.class);
        assertThatThrownBy(() -> client.generate(요청(), null)).isInstanceOf(AiGenerationException.class);
        assertThatThrownBy(() -> client.generate(요청(), Duration.ofSeconds(Long.MAX_VALUE)))
                .isInstanceOf(AiGenerationException.class);
        assertThat(requestCount).hasValue(0);
    }

    // 필수 지침과 입력, 스키마 이름의 누락 거부 확인
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " ")
    @DisplayName("필수 호출 문자열 누락 거부")
    void 필수_호출_문자열_누락_거부(String missing) {
        OpenAiRequest request = 요청();
        List<OpenAiRequest> invalid = List.of(
                new OpenAiRequest(
                        missing,
                        request.input(),
                        request.schemaName(),
                        request.schema()
                ),
                new OpenAiRequest(
                        request.instructions(),
                        missing,
                        request.schemaName(),
                        request.schema()
                ),
                new OpenAiRequest(
                        request.instructions(),
                        request.input(),
                        missing,
                        request.schema()
                )
        );
        for (OpenAiRequest value : invalid) {
            assertThatThrownBy(() -> client.generate(value, TIMEOUT)).isInstanceOf(AiGenerationException.class);
        }
        assertThat(requestCount).hasValue(0);
    }

    // 객체 형식이 아닌 응답 스키마의 전송 전 거부 확인
    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "\"text\""})
    @DisplayName("응답 스키마의 누락과 객체 이외 형식 거부")
    void 응답_스키마의_누락과_객체_이외_형식_거부(String schema) {
        OpenAiRequest request = 요청();
        OpenAiRequest invalid = new OpenAiRequest(
                request.instructions(),
                request.input(),
                request.schemaName(),
                mapper.readTree(schema)
        );
        assertThatThrownBy(() -> client.generate(invalid, TIMEOUT)).isInstanceOf(AiGenerationException.class);
        assertThat(requestCount).hasValue(0);
    }

    // HTTP 상태별 오류 구분과 Client의 내부 재시도 부재 확인
    @ParameterizedTest
    @CsvSource({
            "400, INVALID_REQUEST, false",
            "401, AUTHENTICATION, false",
            "403, AUTHENTICATION, false",
            "404, INVALID_REQUEST, false",
            "408, TIMEOUT, true",
            "429, RATE_LIMITED, true",
            "500, SERVER_ERROR, true",
            "502, SERVER_ERROR, true",
            "503, SERVER_ERROR, true",
            "504, TIMEOUT, true"
    })
    @DisplayName("HTTP 상태별 실패 구분과 단일 호출 유지")
    void HTTP_상태별_실패_구분과_단일_호출_유지(int status, Reason reason, boolean retryable) {
        handler = exchange -> 응답(exchange, status, "upstream failure " + API_KEY);

        AiGenerationException exception = 실패();

        assertThat(exception.getReason()).isEqualTo(reason);
        assertThat(exception.isRetryable()).isEqualTo(retryable);
        assertThat(exception.getMessage()).doesNotContain(API_KEY, "upstream failure");
        assertThat(exception.getCause()).isNull();
        assertThat(requestCount).hasValue(1);
    }

    // 요청 한도와 구분하는 결제 및 이용 한도 오류의 재시도 금지 확인
    @ParameterizedTest
    @ValueSource(strings = {
            "credit_balance_exhausted", "insufficient_quota", "organization_spend_limit_exceeded",
            "project_spend_limit_exceeded", "organization_usage_limit_exceeded"
    })
    @DisplayName("크레딧과 이용 한도 오류의 재시도 불가 판정")
    void 크레딧과_이용_한도_오류의_재시도_불가_판정(String code) {
        handler = exchange -> 응답(exchange, 429,
                "{\"error\":{\"code\":\"" + code + "\",\"type\":\"insufficient_quota\"}}");

        AiGenerationException exception = 실패();

        assertThat(exception.getReason()).isEqualTo(Reason.QUOTA_EXCEEDED);
        assertThat(exception.isRetryable()).isFalse();
        assertThat(requestCount).hasValue(1);
    }

    // 초 단위와 HTTP 날짜 및 잘못된 Retry-After 안내 처리 확인
    @ParameterizedTest
    @CsvSource(value = {
            "3|3", "Thu, 19 Nov 2026 00:00:05 GMT|5",
            "Thu, 19 Nov 2026 00:00:00 GMT|0", "Wed, 18 Nov 2026 00:00:00 GMT|0",
            "invalid|NULL", "-1|NULL"
    }, delimiter = '|', nullValues = "NULL")
    @DisplayName("재시도 대기시간의 초 단위와 HTTP 날짜 해석")
    void 재시도_대기시간의_초_단위와_HTTP_날짜_해석(String retryAfter, Long seconds) {
        handler = exchange -> {
            exchange.getResponseHeaders().set("Retry-After", retryAfter);
            응답(exchange, 429, "{\"error\":{\"code\":\"slow_down\",\"type\":\"rate_limit_error\"}}");
        };

        AiGenerationException exception = 실패();

        assertThat(exception.getReason()).isEqualTo(Reason.RATE_LIMITED);
        assertThat(exception.getRetryAfter()).isEqualTo(seconds == null ? null : Duration.ofSeconds(seconds));
    }

    // 정상 HTTP 응답 안의 제공자 실패 정보와 거절 및 미완료 구분 확인
    @ParameterizedTest
    @CsvSource(value = {
            "{\"status\":\"failed\",\"error\":{\"code\":\"server_error\"}}|SERVER_ERROR",
            "{\"status\":\"incomplete\",\"output\":[]}|INCOMPLETE",
            "{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"refusal\",\"refusal\":\"no\"}]}]}|REFUSAL",
            "{\"status\":\"in_progress\"}|INVALID_RESPONSE",
            "{\"status\":\"completed\",\"output\":[]}|INVALID_RESPONSE",
            "not-json|INVALID_RESPONSE",
            "null|INVALID_RESPONSE"
    }, delimiter = '|')
    @DisplayName("거절과 미완료 및 제공자 실패 응답 구분")
    void 거절과_미완료_및_제공자_실패_응답_구분(String body, Reason reason) {
        handler = exchange -> 응답(exchange, 200, body);

        assertThat(실패().getReason()).isEqualTo(reason);
        assertThat(requestCount).hasValue(1);
    }

    // 알려진 사유와 새 사유 및 미제공 값의 보존과 무조건 재시도 방지
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"max_output_tokens", "content_filter", "max_messages", "steered", "new_reason", " "})
    @DisplayName("미완료 사유 보존과 자동 재시도 금지")
    void 미완료_사유_보존과_자동_재시도_금지(String reason) {
        ObjectNode body = mapper.createObjectNode().put("status", "incomplete");
        body.putObject("incomplete_details").put("reason", reason);
        handler = exchange -> 응답(exchange, 200, mapper.writeValueAsString(body));

        AiGenerationException exception = 실패();

        assertThat(exception.getReason()).isEqualTo(Reason.INCOMPLETE);
        assertThat(exception.isRetryable()).isFalse();
        assertThat(exception.getIncompleteReason()).isEqualTo(reason == null || reason.isBlank() ? null : reason);
        assertThat(requestCount).hasValue(1);
    }

    // 출력 JSON 원문과 모델의 잘못된 형식 거부 확인
    @ParameterizedTest
    @ValueSource(strings = {"not-json", "[]", "null", "{} {}"})
    @DisplayName("구조화된 출력의 잘못된 JSON 거부")
    void 구조화된_출력의_잘못된_JSON_거부(String text) {
        JsonNode body = mapper.readTree(SUCCESS);
        ObjectNode content = (ObjectNode) body.path("output")
                .path(1)
                .path("content")
                .path(0);
        content.put("text", text);
        handler = exchange -> 응답(exchange, 200, mapper.writeValueAsString(body));

        assertThat(실패().getReason()).isEqualTo(Reason.INVALID_RESPONSE);
    }

    // 사용량 미제공을 0으로 바꾸지 않는 원본 정보 유지 확인
    @Test
    @DisplayName("사용량과 세부 사용량 미제공의 null 유지")
    void 사용량과_세부_사용량_미제공의_null_유지() {
        ObjectNode body = (ObjectNode) mapper.readTree(SUCCESS);
        body.remove("usage");
        handler = exchange -> 응답(exchange, 200, mapper.writeValueAsString(body));
        assertThat(client.generate(요청(), TIMEOUT).usage()).isNull();

        body.putObject("usage").put("input_tokens", 100);
        assertThat(client.generate(요청(), TIMEOUT).usage())
                .isEqualTo(new OpenAiResponse.TokenUsage(100L, null, null, null));
    }

    // 제공된 사용량을 임의의 정수로 변환하지 않는 형식과 범위 검증
    @ParameterizedTest
    @ValueSource(strings = {"-1", "1.5", "\"100\"", "9223372036854775808"})
    @DisplayName("음수와 잘못된 형식 및 범위 초과 사용량 거부")
    void 음수와_잘못된_형식_및_범위_초과_사용량_거부(String tokens) {
        ObjectNode body = (ObjectNode) mapper.readTree(SUCCESS);
        ((ObjectNode) body.path("usage")).set("input_tokens", mapper.readTree(tokens));
        handler = exchange -> 응답(exchange, 200, mapper.writeValueAsString(body));

        assertThat(실패().getReason()).isEqualTo(Reason.INVALID_RESPONSE);
    }

    // 연결할 수 없는 로컬 서버의 통신 실패 구분 확인
    @Test
    @DisplayName("연결 실패의 네트워크 오류 구분")
    void 연결_실패의_네트워크_오류_구분() {
        server.stop(0);

        AiGenerationException exception = 실패();

        assertThat(exception.getReason()).isEqualTo(Reason.NETWORK_ERROR);
        assertThat(exception.isRetryable()).isTrue();
    }

    // 호출 중단 시 재시도 방지와 스레드의 인터럽트 상태 유지 확인
    @Test
    @DisplayName("호출 중단의 인터럽트 유지와 재시도 금지")
    void 호출_중단의_인터럽트_유지와_재시도_금지() {
        Thread.currentThread().interrupt();
        try {
            AiGenerationException exception = 실패();
            assertThat(exception.getReason()).isEqualTo(Reason.INTERRUPTED);
            assertThat(exception.isRetryable()).isFalse();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    // 헤더 전 지연과 헤더 수신 후 본문 지연 모두 요청 제한시간 적용 확인
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("응답 헤더와 본문 지연의 시간 초과")
    void 응답_헤더와_본문_지연의_시간_초과(boolean sendHeaders) throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        handler = exchange -> {
            try {
                if (sendHeaders) {
                    exchange.sendResponseHeaders(200, 0);
                    exchange.getResponseBody().write('{');
                    exchange.getResponseBody().flush();
                }
                entered.countDown();
                대기(release);
            } finally {
                exchange.close();
            }
        };

        Future<AiGenerationException> result = clientExecutor.submit(() -> catchThrowableOfType(
                AiGenerationException.class,
                () -> client.generate(요청(), Duration.ofMillis(700))
        ));
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(result.get(5, TimeUnit.SECONDS).getReason()).isEqualTo(Reason.TIMEOUT);
            assertThat(requestCount).hasValue(1);
        } finally {
            release.countDown();
        }
    }

    // 긴 요청의 팩토리(요청 생성기) 설정이 짧은 요청의 제한시간을 덮지 않는지 확인
    @Test
    @DisplayName("동시 요청의 제한시간 독립 적용")
    void 동시_요청의_제한시간_독립_적용() throws Exception {
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        handler = exchange -> {
            entered.countDown();
            대기(release);
            응답(exchange, 200, SUCCESS);
        };

        Future<AiGenerationException> shortRequest = clientExecutor.submit(() -> catchThrowableOfType(
                AiGenerationException.class,
                () -> client.generate(요청(), Duration.ofMillis(900))
        ));
        Future<OpenAiResponse> longRequest = clientExecutor.submit(() -> client.generate(요청(), Duration.ofSeconds(8)));
        try {
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(shortRequest.get(5, TimeUnit.SECONDS).getReason()).isEqualTo(Reason.TIMEOUT);
            assertThat(longRequest.isDone()).isFalse();
            release.countDown();
            assertThat(longRequest.get(5, TimeUnit.SECONDS).outputJson()).isEqualTo("{\"days\":[]}");
            assertThat(requestCount).hasValue(2);
        } finally {
            release.countDown();
        }
    }

    // 수신은 끝났지만 JSON 변환 중 기한이 지난 응답의 성공 처리 방지
    @Test
    @DisplayName("응답 수신 후 변환 중 기한 만료의 성공 거부")
    void 응답_수신_후_변환_중_기한_만료의_성공_거부() throws Exception {
        CountDownLatch parsing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ObjectMapper slowMapper = mock(ObjectMapper.class);
        when(slowMapper.readTree(anyString())).thenAnswer(invocation -> {
            String body = invocation.getArgument(0);
            if (SUCCESS.equals(body)) {
                parsing.countDown();
                대기(release);
            }
            return mapper.readTree(body);
        });
        OpenAiClient slowClient = new OpenAiClient(
                baseClient,
                httpClient,
                clientExecutor,
                new OpenAiProperties(API_KEY, MODEL),
                slowMapper,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        Future<AiGenerationException> result = clientExecutor.submit(() -> catchThrowableOfType(
                AiGenerationException.class,
                () -> slowClient.generate(요청(), Duration.ofSeconds(1))
        ));
        try {
            assertThat(parsing.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> result.get(1200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            release.countDown();
            assertThat(result.get(5, TimeUnit.SECONDS).getReason()).isEqualTo(Reason.TIMEOUT);
        } finally {
            release.countDown();
        }
    }

    // 설정한 풀의 스레드 재사용과 포화 즉시 실패 및 내부 오류 변환 확인
    @Test
    @DisplayName("본문 전송 풀의 스레드 재사용과 포화 즉시 거부")
    void 본문_전송_풀의_스레드_재사용과_포화_즉시_거부() throws Exception {
        ThreadPoolTaskExecutor executor = new OpenAiConfig().openAiRequestExecutor();
        executor.initialize();
        CountDownLatch release = new CountDownLatch(1);
        try {
            Set<Thread> workers = new HashSet<>();
            int executions = executor.getMaxPoolSize() * 2 + 1;
            for (int index = 0; index < executions; index++) {
                workers.add(executor.submit(Thread::currentThread).get(5, TimeUnit.SECONDS));
            }
            assertThat(workers).hasSizeLessThan(executions);
            assertThat(workers.size()).isLessThanOrEqualTo(executor.getMaxPoolSize());

            전송_작업_대기_준비(executor, release);
            for (int index = 0; index < executor.getQueueCapacity(); index++) {
                executor.execute(() -> {});
            }
            assertThat(executor.getQueueSize()).isEqualTo(executor.getQueueCapacity());
            OpenAiClient saturated = 호출_객체(new OpenAiProperties(API_KEY, MODEL), executor);

            assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
                AiGenerationException exception = catchThrowableOfType(
                        AiGenerationException.class,
                        () -> saturated.generate(요청(), TIMEOUT)
                );
                assertThat(exception.getReason()).isEqualTo(Reason.LOCAL_CAPACITY);
                assertThat(exception.isRetryable()).isFalse();
            });
        } finally {
            release.countDown();
            executor.shutdown();
            assertThat(executor.getThreadPoolExecutor().awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    // 본문 전송 작업의 대기열 체류 시간도 호출 제한에 포함되는지 확인
    @Test
    @DisplayName("본문 전송 대기열의 호출 제한시간 적용")
    void 본문_전송_대기열의_호출_제한시간_적용() throws Exception {
        ThreadPoolTaskExecutor executor = new OpenAiConfig().openAiRequestExecutor();
        executor.initialize();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch queued = new CountDownLatch(1);
        try {
            전송_작업_대기_준비(executor, release);
            // 실제 풀에 들어간 시점만 관찰하고 전송과 제한시간 처리는 원래 Client에 위임
            OpenAiClient queuedClient = 호출_객체(new OpenAiProperties(API_KEY, MODEL), task -> {
                executor.execute(task);
                queued.countDown();
            });
            Future<AiGenerationException> result = clientExecutor.submit(() -> catchThrowableOfType(
                    AiGenerationException.class,
                    () -> queuedClient.generate(요청(), Duration.ofMillis(700))
            ));

            assertThat(queued.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(result.get(5, TimeUnit.SECONDS).getReason()).isEqualTo(Reason.TIMEOUT);
        } finally {
            release.countDown();
            executor.shutdown();
            assertThat(executor.getThreadPoolExecutor().awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    // OpenAI 설정과 Client만 등록하는 DB 없는 테스트 컨텍스트
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(OpenAiProperties.class)
    @Import({OpenAiConfig.class, OpenAiClient.class, TimeConfig.class})
    static class OpenAiTestConfig {
    }

    // 테스트 서버에 도착한 요청의 검증용 사본
    private record CapturedRequest(String method, String authorization, String contentType, JsonNode body) {
    }

    // 설정별 로컬 서버 호출 객체 생성
    private OpenAiClient 호출_객체(OpenAiProperties properties) {
        return 호출_객체(properties, clientExecutor);
    }

    // 본문 전송 자원별 로컬 서버 호출 객체 생성
    private OpenAiClient 호출_객체(OpenAiProperties properties, Executor executor) {
        return new OpenAiClient(
                baseClient,
                httpClient,
                executor,
                properties,
                mapper,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    // 실제 전송 풀의 모든 스레드를 점유한 상태 준비
    private void 전송_작업_대기_준비(
            ThreadPoolTaskExecutor executor,
            CountDownLatch release
    ) throws InterruptedException {
        CountDownLatch started = new CountDownLatch(executor.getMaxPoolSize());
        for (int index = 0; index < executor.getMaxPoolSize(); index++) {
            executor.execute(() -> {
                started.countDown();
                대기(release);
            });
        }
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
    }

    // 업무 규칙과 분리한 최소 구조화 출력 요청
    private OpenAiRequest 요청() {
        return new OpenAiRequest(
                "정해진 JSON 형식으로 응답",
                "{\"ingredients\":[]}",
                "test_plan",
                mapper.readTree("""
                        {
                          "type": "object",
                          "properties": {"days": {"type": "array", "items": {"type": "string"}}},
                          "required": ["days"],
                          "additionalProperties": false
                        }
                        """)
        );
    }

    // 단일 호출의 실패 정보 추출
    private AiGenerationException 실패() {
        return catchThrowableOfType(AiGenerationException.class, () -> client.generate(요청(), TIMEOUT));
    }

    // 서버의 처리 시점 제어와 실패 시 무한 대기 방지
    private void 대기(CountDownLatch release) {
        try {
            release.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    // UTF-8 JSON 응답 전송과 시간 초과로 닫힌 연결 정리
    private void 응답(HttpExchange exchange, int status, String body) throws IOException {
        try (exchange) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
