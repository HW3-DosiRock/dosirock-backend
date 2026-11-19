package com.dosirock.mealplan.service;

import com.dosirock.external.ai.OpenAiClient;
import com.dosirock.external.ai.config.OpenAiConfig;
import com.dosirock.external.ai.config.OpenAiProperties;
import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.external.ai.dto.OpenAiResponse;
import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.global.config.TimeConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

// 실행 조건: 실행 환경변수에 RUN_OPENAI_LIVE_TESTS=true 설정, 실제 유료 API 호출
// 인증 설정: OPENAI_API_KEY와 OPENAI_MODEL은 환경변수 또는 .env에서 읽기
// 작업 디렉터리: 프로젝트 루트, 호출 결과는 build/ai-live에 저장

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

    // 14종 보유와 국물 포함 입력을 전체 생성 Service로 검증
    @ParameterizedTest
    @ValueSource(ints = {2, 3})
    @DisplayName("14종 보유와 국물 포함의 실제 주간 제안 생성")
    void 보유_조건별_실제_주간_제안_생성(int index) {
        // Gradle 단독 실행에서도 테스트를 찾도록 실행 시점에 유료 호출 여부 판정
        assumeTrue("true".equals(System.getenv("RUN_OPENAI_LIVE_TESTS")),
                "실호출은 RUN_OPENAI_LIVE_TESTS=true일 때만 실행합니다.");
        runner.run(context -> {
            OpenAiProperties properties = context.getBean(OpenAiProperties.class);
            assertThat(properties.apiKey()).as(".env의 OPENAI_API_KEY 설정 여부").isNotBlank();
            assertThat(properties.model()).as(".env의 OPENAI_MODEL 설정 여부").isNotBlank();

            Path directory = Path.of("build", "ai-live", Instant.now().toString().replace(':', '-'),
                    index == 2 ? "selected-14" : "soup-14");
            Files.createDirectories(directory);
            long startedAt = System.nanoTime();
            AtomicInteger attempts = new AtomicInteger();
            var summary = new LinkedHashMap<String, Object>();
            summary.put("requestedModel", properties.model());
            try (WeeklyTestData data = new WeeklyTestData()) {
                var input = data.input(index);
                Files.writeString(directory.resolve("input.json"), data.mapper.writeValueAsString(input));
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
                        metadata.put("validationErrors", data.validation.validate(input, response.outputJson()).errors());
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
                    var service = new AiMealPlanGenerationService(client, data.prompt, data.validation);
                    var result = service.generate(input);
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
