package com.dosirock.mealplan.service;

import com.dosirock.external.ai.OpenAiClient;
import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.external.ai.dto.OpenAiResponse;
import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.external.ai.exception.AiGenerationException.Reason;
import com.dosirock.mealplan.dto.AiMealPlanDayRequest;
import com.dosirock.mealplan.dto.AiMealPlanRequest;
import com.dosirock.mealplan.dto.AiMealPlanResponse;
import com.dosirock.mealplan.service.AiMealPlanValidationService.ValidationResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

// 주간 계획 최초 생성과 주간 계획 및 요일별 계획 다시 제안의 AI 호출과 검증 및 전체 제한시간 처리
@Service
public class AiMealPlanGenerationService {

    // 프롬프트 구성과 호출, 검증 및 재시도 대기를 합산한 제한
    private static final Duration TOTAL_TIMEOUT = Duration.ofSeconds(180);
    // 최초 1회와 추가 1회를 합산한 호출 상한
    private static final int MAX_ATTEMPTS = 2;

    // 재시도 없이 1회만 호출하는 외부 통신
    private final OpenAiClient client;
    // 최초 요청과 검증 실패 피드백을 붙인 재요청 구성
    private final AiMealPlanPromptService prompt;
    // 응답 변환과 서비스 규칙 검사
    private final AiMealPlanValidationService validation;
    // 현재 나노초 시각을 반환하는 함수, 테스트에서는 가상 시각으로 교체
    private final LongSupplier nanoTime;
    // 지정 시간만큼 대기하는 함수, 테스트에서는 실제 대기 없이 경과시간 반영
    private final Consumer<Duration> sleeper;

    // 생성자: 운영용 경과시간 측정과 중단 가능한 대기 함수 연결
    @Autowired
    public AiMealPlanGenerationService(
            OpenAiClient client,
            AiMealPlanPromptService prompt,
            AiMealPlanValidationService validation
    ) {
        this(
                client,
                prompt,
                validation,
                System::nanoTime,
                AiMealPlanGenerationService::sleep
        );
    }

    // 생성자: 실제 시간을 기다리지 않는 경계 테스트용 시간 측정과 대기 함수 전달
    AiMealPlanGenerationService(
            OpenAiClient client,
            AiMealPlanPromptService prompt,
            AiMealPlanValidationService validation,
            LongSupplier nanoTime,
            Consumer<Duration> sleeper
    ) {
        this.client = client;
        this.prompt = prompt;
        this.validation = validation;
        this.nanoTime = nanoTime;
        this.sleeper = sleeper;
    }

    // 최초 호출과 추가 1회 안에서 검증된 제안 반환, 최종 실패는 예외로 전달
    public AiMealPlanResponse generate(AiMealPlanRequest input) {
        return generate(() -> prompt.createRequest(input), output -> validation.validate(input, output));
    }

    // 기존 계획과 변경한 추천 조건을 반영한 주간 계획 다시 제안 결과 반환
    public AiMealPlanResponse regenerate(AiMealPlanRequest input, AiMealPlanResponse previousPlan) {
        return generate(
                () -> prompt.createRegenerationRequest(input, previousPlan),
                output -> validation.validate(input, output)
        );
    }

    // 선택한 요일만 생성한 뒤 유지할 요일과 합쳐 검증한 주간 계획 반환
    public AiMealPlanResponse generateDay(AiMealPlanDayRequest input) {
        return generate(() -> prompt.createDayRequest(input), output -> validation.validateDay(input, output));
    }

    // 경로별 요청 구성과 검증 함수를 전달받아 같은 호출 횟수 및 전체 제한시간으로 처리
    private AiMealPlanResponse generate(
            Supplier<OpenAiRequest> requestFactory,
            Function<String, ValidationResult> responseValidator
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
                // 제공자가 요구한 대기를 생략하지 않고 전체 남은 시간에 포함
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
            // 검증 실패에만 직전 출력과 오류를 첨부, 다음 통신 실패에서도 이 요청 유지
            request = prompt.createRetryRequest(originalRequest, output.outputJson(), result.errors());
        }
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
