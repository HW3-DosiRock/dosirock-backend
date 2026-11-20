package com.dosirock.mealplan.service;

import com.dosirock.external.ai.OpenAiClient;
import com.dosirock.external.ai.config.OpenAiConfig;
import com.dosirock.external.ai.config.OpenAiProperties;
import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.external.ai.dto.OpenAiResponse;
import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.external.ai.service.AiGenerationService;
import com.dosirock.global.config.TimeConfig;
import com.dosirock.mealplan.dto.AiMealPlanDayRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

// 실행 조건: 실행 환경변수에 RUN_OPENAI_LIVE_TESTS=true 설정, 실제 유료 API 호출

// 명시적 실행 조건에서만 유료 호출하는 생성 흐름 검증과 비공개 결과 기록
class AiMealPlanLiveTest {

    // ConfigDataApplicationContextInitializer: application.yaml과 거기서 불러오는 .env를 그대로 적용
    // 실제 애플리케이션과 같은 인증 설정 및 HTTP 자원을 사용하고 종료도 Spring에 맡김
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(
                    JacksonAutoConfiguration.class,
                    HttpMessageConvertersAutoConfiguration.class,
                    RestClientAutoConfiguration.class
            ))
            .withUserConfiguration(OpenAiLiveConfig.class);

    // 보유 조건별 주간 계획 생성과 주간 계획 및 요일별 계획 다시 제안의 선택 실행 검증
    @ParameterizedTest
    @CsvSource({"CREATE, 2", "CREATE, 3", "WEEKLY, 2", "DAY, 3"})
    @DisplayName("입력 조건과 생성 범위별 실제 AI 제안 생성")
    void 입력_조건과_생성_범위별_실제_AI_제안_생성(String mode, int index) {
        // Gradle 단독 실행에서도 테스트를 찾도록 실행 시점에 유료 호출 여부 판정
        assumeTrue("true".equals(System.getenv("RUN_OPENAI_LIVE_TESTS")),
                "실호출은 RUN_OPENAI_LIVE_TESTS=true일 때만 실행합니다.");
        runner.run(context -> {
            OpenAiProperties properties = context.getBean(OpenAiProperties.class);
            assertThat(properties.apiKey()).as(".env의 OPENAI_API_KEY 설정 여부").isNotBlank();
            assertThat(properties.model()).as(".env의 OPENAI_MODEL 설정 여부").isNotBlank();

            Path directory = Path.of("build", "ai-live", Instant.now().toString().replace(':', '-'),
                    mode + (index == 2 ? "-selected-14" : "-soup-14"));
            Files.createDirectories(directory);
            long startedAt = System.nanoTime();
            AtomicInteger attempts = new AtomicInteger();
            var summary = new LinkedHashMap<String, Object>();
            summary.put("requestedModel", properties.model());
            summary.put("mode", mode);
            try (WeeklyTestData data = new WeeklyTestData()) {
                var input = data.input(index);
                // 다시 제안의 기존 구성은 고정 자료 사용, 준비용 추가 유료 호출 없음
                var previousPlan = data.response(index);
                var dayInput = new AiMealPlanDayRequest(input, previousPlan, DayOfWeek.WEDNESDAY);
                Files.writeString(directory.resolve("input.json"), data.mapper.writeValueAsString(
                        "DAY".equals(mode) ? dayInput : input));
                if (!"CREATE".equals(mode)) {
                    Files.writeString(directory.resolve("previous-plan.json"), data.mapper.writeValueAsString(previousPlan));
                }
                var client = spy(context.getBean(OpenAiClient.class));

                // Client의 실제 호출은 유지하고 인증 헤더를 제외한 요청과 제공자 결과만 기록
                doAnswer(invocation -> {
                    int attempt = attempts.incrementAndGet();
                    OpenAiRequest request = invocation.getArgument(0);
                    Files.writeString(directory.resolve("request-" + attempt + ".json"), data.mapper.writeValueAsString(request));
                    long callStartedAt = System.nanoTime();
                    var metadata = new LinkedHashMap<String, Object>();
                    metadata.put("timeout", invocation.getArgument(1).toString());
                    try {
                        OpenAiResponse response = (OpenAiResponse) invocation.callRealMethod();
                        Files.writeString(directory.resolve("response-" + attempt + ".json"), data.mapper.writeValueAsString(response));
                        metadata.put("actualModel", response.model());
                        metadata.put("usage", response.usage());
                        metadata.put("validationErrors", "DAY".equals(mode)
                                ? data.validation.validateDay(dayInput, response.outputJson()).errors()
                                : data.validation.validate(input, response.outputJson()).errors());
                        return response;
                    } catch (AiGenerationException exception) {
                        metadata.put("failure", exception.getReason().name());
                        throw exception;
                    } finally {
                        metadata.put("seconds", (System.nanoTime() - callStartedAt) / 1_000_000_000.0);
                        Files.writeString(directory.resolve("metadata-" + attempt + ".json"), data.mapper.writeValueAsString(metadata));
                    }
                }).when(client).generate(any(), any());

                // 성공 여부와 관계없이 사용 모델과 모든 시도 원문 보존
                try {
                    var service = new AiMealPlanGenerationService(
                            new AiGenerationService(client, data.mapper),
                            data.prompt,
                            data.validation
                    );
                    var result = switch (mode) {
                        case "WEEKLY" -> service.regenerate(input, previousPlan);
                        case "DAY" -> service.generateDay(dayInput);
                        default -> service.generate(input);
                    };
                    Files.writeString(directory.resolve("plan.json"), data.mapper.writeValueAsString(result));
                    summary.put("success", true);
                    assertThat(result.days()).hasSize(5);
                } catch (AiGenerationException exception) {
                    summary.put("success", false);
                    summary.put("failure", exception.getReason().name());
                    throw exception;
                } finally {
                    summary.put("attempts", attempts.get());
                    summary.put("seconds", (System.nanoTime() - startedAt) / 1_000_000_000.0);
                    Files.writeString(directory.resolve("summary.json"), data.mapper.writeValueAsString(summary));
                }
            }
        });
    }

    // 실제 호출에 필요한 OpenAI 설정과 통신 자원만 등록하는 테스트 컨텍스트
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(OpenAiProperties.class)
    @Import({OpenAiConfig.class, OpenAiClient.class, TimeConfig.class})
    static class OpenAiLiveConfig {
    }
}
