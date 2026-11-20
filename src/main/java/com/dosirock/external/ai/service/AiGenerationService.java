package com.dosirock.external.ai.service;

import com.dosirock.external.ai.OpenAiClient;
import com.dosirock.external.ai.dto.AiValidationResult;
import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.external.ai.dto.OpenAiResponse;
import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.external.ai.exception.AiGenerationException.Reason;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

// AI 호출과 응답 검증의 재시도 및 전체 제한시간 처리
@Service
public class AiGenerationService {

    // 프롬프트 구성과 호출, 검증 및 재시도 대기를 합산한 제한
    private static final Duration TOTAL_TIMEOUT = Duration.ofSeconds(180);
    // 최초 1회와 추가 1회를 합산한 호출 상한
    private static final int MAX_ATTEMPTS = 2;

    // 재시도 없이 1회만 호출하는 외부 통신
    private final OpenAiClient client;
    // 검증 오류 피드백을 추가할 입력 JSON 변환
    private final ObjectMapper mapper;
    // 경과시간 측정, 테스트에서는 가상 시각으로 교체
    private final LongSupplier nanoTime;
    // 재시도 대기, 테스트에서는 실제 대기 없이 경과시간 반영
    private final Consumer<Duration> sleeper;

    // 생성자: 운영용 경과시간 측정과 중단 가능한 대기 함수 연결
    @Autowired
    public AiGenerationService(OpenAiClient client, ObjectMapper mapper) {
        this(client, mapper, System::nanoTime, AiGenerationService::sleep);
    }

    // 생성자: 경계 테스트용 시간 측정과 대기 함수 전달
    AiGenerationService(
            OpenAiClient client,
            ObjectMapper mapper,
            LongSupplier nanoTime,
            Consumer<Duration> sleeper
    ) {
        this.client = client;
        this.mapper = mapper;
        this.nanoTime = nanoTime;
        this.sleeper = sleeper;
    }

    // 요청 구성부터 응답 검증까지 같은 호출 횟수와 전체 제한시간으로 처리
    public <T> T generate(
            Supplier<OpenAiRequest> requestFactory,
            Function<String, AiValidationResult<T>> responseValidator
    ) {
        long startedAt = nanoTime.getAsLong();
        remaining(startedAt);
        // 피드백 재시도에서도 지침과 입력을 유지할 최초 요청 보관
        OpenAiRequest originalRequest = requestFactory.get();
        OpenAiRequest request = originalRequest;
        int attempts = 0;
        while (true) {
            // 통신 오류와 검증 실패가 같은 추가 호출 기회를 사용하도록 횟수 합산
            boolean lastAttempt = ++attempts == MAX_ATTEMPTS;
            OpenAiResponse output;
            try {
                output = client.generate(request, remaining(startedAt));
            } catch (AiGenerationException exception) {
                if (exception.getReason() == Reason.INTERRUPTED) {
                    Thread.currentThread().interrupt();
                    throw exception;
                }
                remaining(startedAt);
                if (!exception.isRetryable() || lastAttempt) {
                    throw exception;
                }
                // AI 서버가 안내한 재시도 대기시간도 전체 제한시간에 포함
                Duration wait = exception.getRetryAfter();
                if (wait != null && !wait.isNegative() && !wait.isZero()) {
                    if (wait.compareTo(remaining(startedAt)) >= 0) {
                        throw new AiGenerationException(Reason.TIMEOUT);
                    }
                    sleeper.accept(wait);
                }
                continue;
            }
            remaining(startedAt);
            var result = responseValidator.apply(output.outputJson());
            // 응답 수신뿐 아니라 마지막 검증까지 제한시간 안에 완료된 결과만 성공
            remaining(startedAt);
            if (result.isValid()) {
                return result.response();
            }
            if (lastAttempt) {
                throw new AiGenerationException(Reason.VALIDATION_FAILED);
            }
            // 검증 실패 시 최초 요청에 직전 응답과 검증 오류를 추가
            request = createRetryRequest(originalRequest, output.outputJson(), result.errors());
        }
    }

    // 완성된 최초 요청에 직전 출력과 검증 오류를 추가한 재요청 구성
    private OpenAiRequest createRetryRequest(
            OpenAiRequest original,
            String previousOutput,
            List<String> errors
    ) {
        if (original == null || previousOutput == null || errors == null || errors.isEmpty()) {
            throw new IllegalArgumentException("최초 요청과 직전 출력 및 검증 오류는 필수입니다.");
        }
        // 최초 입력의 사본에 피드백 추가, 지침과 응답 스키마 유지
        ObjectNode input = (ObjectNode) mapper.readTree(original.input());
        ObjectNode feedback = input.putObject("validationFeedback");
        feedback.put("previousOutput", previousOutput);
        feedback.set("errors", mapper.valueToTree(errors));
        return new OpenAiRequest(
                original.instructions(),
                mapper.writeValueAsString(input),
                original.schemaName(),
                original.schema()
        );
    }

    // 시스템 시각 변경에 영향받지 않는 남은 시간 계산과 스레드 중단 확인
    private Duration remaining(long startedAt) {
        if (Thread.currentThread().isInterrupted()) {
            throw new AiGenerationException(Reason.INTERRUPTED);
        }
        long nanos = TOTAL_TIMEOUT.toNanos() - (nanoTime.getAsLong() - startedAt);
        if (nanos <= 0) {
            throw new AiGenerationException(Reason.TIMEOUT);
        }
        return Duration.ofNanos(nanos);
    }

    // 대기 중 중단 상태를 복원하고 추가 호출 없이 실패 전달
    private static void sleep(Duration duration) {
        try {
            TimeUnit.NANOSECONDS.sleep(duration.toNanos());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AiGenerationException(Reason.INTERRUPTED);
        }
    }
}
