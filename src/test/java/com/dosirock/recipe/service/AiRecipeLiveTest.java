package com.dosirock.recipe.service;

import com.dosirock.external.ai.OpenAiClient;
import com.dosirock.external.ai.config.OpenAiConfig;
import com.dosirock.external.ai.config.OpenAiProperties;
import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.external.ai.dto.OpenAiResponse;
import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.external.ai.service.AiGenerationService;
import com.dosirock.global.config.TimeConfig;
import com.dosirock.recipe.RecipeTestData;
import com.dosirock.recipe.dto.AiRecipeResponse.Status;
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
// 국과 조리 요리의 실제 생성 결과 및 인증 정보를 제외한 요청과 응답 기록
class AiRecipeLiveTest {

    // application.yaml과 .env를 읽고 기존 AI 통신 자원의 생성 및 종료를 Spring에 위임
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(
                    JacksonAutoConfiguration.class,
                    HttpMessageConvertersAutoConfiguration.class,
                    RestClientAutoConfiguration.class
            ))
            .withUserConfiguration(OpenAiLiveConfig.class);

    // 저장된 고정 메뉴로 실제 조리법을 생성하고 모든 시도의 결과 보관
    @ParameterizedTest
    @ValueSource(strings = {"meat", "soup"})
    @DisplayName("국과 조리 요리의 실제 AI 조리법 생성")
    void 국과_조리_요리의_실제_AI_조리법_생성(String id) {
        // IntelliJ와 Gradle에서 같은 테스트를 찾되 명시적 실행 조건 없이는 유료 호출 제외
        assumeTrue(
                "true".equals(System.getenv("RUN_OPENAI_LIVE_TESTS")),
                "실호출은 RUN_OPENAI_LIVE_TESTS=true일 때만 실행합니다."
        );
        runner.run(context -> {
            OpenAiProperties properties = context.getBean(OpenAiProperties.class);
            assertThat(properties.apiKey()).as("OPENAI_API_KEY 설정 여부").isNotBlank();
            assertThat(properties.model()).as("OPENAI_MODEL 설정 여부").isNotBlank();
            Path directory = Path.of("build", "recipe-live", Instant.now().toString().replace(':', '-'), id);
            Files.createDirectories(directory);
            AtomicInteger attempts = new AtomicInteger();
            long startedAt = System.nanoTime();
            var summary = new LinkedHashMap<String, Object>();
            summary.put("requestedModel", properties.model());

            try (RecipeTestData data = new RecipeTestData()) {
                var input = data.input(id);
                Files.writeString(directory.resolve("input.json"), data.mapper.writeValueAsString(input));
                var client = spy(context.getBean(OpenAiClient.class));

                // 인증 헤더는 기록하지 않고 실제 호출의 요청과 응답 및 사용량만 보관
                doAnswer(invocation -> {
                    int attempt = attempts.incrementAndGet();
                    OpenAiRequest request = invocation.getArgument(0);
                    Files.writeString(
                            directory.resolve("request-" + attempt + ".json"),
                            data.mapper.writeValueAsString(request)
                    );
                    long callStartedAt = System.nanoTime();
                    var metadata = new LinkedHashMap<String, Object>();
                    metadata.put("timeout", invocation.getArgument(1).toString());
                    try {
                        OpenAiResponse response = (OpenAiResponse) invocation.callRealMethod();
                        Files.writeString(
                                directory.resolve("response-" + attempt + ".json"),
                                data.mapper.writeValueAsString(response)
                        );
                        metadata.put("actualModel", response.model());
                        metadata.put("usage", response.usage());
                        metadata.put(
                                "validationErrors",
                                data.validation.validate(input, response.outputJson()).errors()
                        );
                        return response;
                    } catch (AiGenerationException exception) {
                        metadata.put("failure", exception.getReason().name());
                        throw exception;
                    } finally {
                        metadata.put("seconds", (System.nanoTime() - callStartedAt) / 1_000_000_000.0);
                        Files.writeString(
                                directory.resolve("metadata-" + attempt + ".json"),
                                data.mapper.writeValueAsString(metadata)
                        );
                    }
                }).when(client).generate(any(), any());

                // 작성 불가도 결과에 남기며 생성 실패 시에도 시도 횟수와 경과시간 보존
                try {
                    var service = new AiRecipeGenerationService(
                            new AiGenerationService(client, data.mapper),
                            data.prompt,
                            data.validation
                    );
                    var result = service.generate(input);
                    Files.writeString(directory.resolve("recipe.json"), data.mapper.writeValueAsString(result));
                    summary.put("status", result.status());
                    summary.put("success", result.status() == Status.OK);
                    assertThat(result.status()).isEqualTo(Status.OK);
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

    // 실제 호출에 필요한 기존 AI 설정과 통신 자원만 등록하는 테스트 컨텍스트
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(OpenAiProperties.class)
    @Import({OpenAiConfig.class, OpenAiClient.class, TimeConfig.class})
    static class OpenAiLiveConfig {
    }
}
