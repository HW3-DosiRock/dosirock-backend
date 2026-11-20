package com.dosirock.mealplan.service;

import com.dosirock.external.ai.OpenAiClient;
import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.external.ai.dto.OpenAiResponse;
import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.external.ai.exception.AiGenerationException.Reason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// 실제 유료 호출 없이 재시도 합산과 피드백 및 전체 제한시간 검증
class AiMealPlanGenerationServiceTest {

    private final WeeklyTestData data = new WeeklyTestData();
    private final OpenAiClient client = mock(OpenAiClient.class);
    private final AiMealPlanPromptService prompt = spy(data.prompt);
    private final AiMealPlanValidationService validation = spy(data.validation);
    private final AtomicLong nanos = new AtomicLong();
    private final List<Duration> waits = new ArrayList<>();
    private final AiMealPlanGenerationService service = new AiMealPlanGenerationService(
            client,
            prompt,
            validation,
            nanos::get,
            duration -> {
                waits.add(duration);
                nanos.addAndGet(duration.toNanos());
            }
    );

    // 다른 테스트에 영향을 주지 않는 중단 상태와 검증 자원 정리
    @AfterEach
    void 자원과_중단_상태_정리() {
        Thread.interrupted();
        data.close();
    }

    // 운영 생성자의 시간 측정으로도 최초 정상 결과의 단일 호출 확인
    @Test
    @DisplayName("최초 정상 응답의 단일 호출과 반환")
    void 최초_정상_응답의_단일_호출과_반환() {
        when(client.generate(any(), any())).thenReturn(validOutput());
        var result = new AiMealPlanGenerationService(client, prompt, validation).generate(data.input(2));
        assertThat(result.days()).hasSize(5);
        verify(client).generate(any(), any());
    }

    // 검증 오류가 다음 요청의 피드백에 실제로 들어가는지 확인
    @Test
    @DisplayName("검증 실패의 직전 출력과 오류 피드백 및 두 번째 성공")
    void 검증_실패의_직전_출력과_오류_피드백_및_두_번째_성공() {
        when(client.generate(any(), any())).thenReturn(invalidOutput(), validOutput());
        assertThat(service.generate(data.input(2)).days()).hasSize(5);
        ArgumentCaptor<OpenAiRequest> requests = ArgumentCaptor.forClass(OpenAiRequest.class);
        verify(client, times(2)).generate(requests.capture(), any());
        var feedback = data.mapper.readTree(requests.getAllValues().get(1).input())
                .path("validationFeedback");
        assertThat(feedback.path("previousOutput").asString()).isEqualTo("{}");
        assertThat(feedback.path("errors").size()).isPositive();
        assertThat(data.mapper.readTree(requests.getAllValues().get(0).input()).has("validationFeedback")).isFalse();
        verify(prompt).createRequest(any());
        verify(prompt).createRetryRequest(same(requests.getAllValues().get(0)), any(), any());
    }

    // 상한을 넘는 사용량을 저장 가능한 결과로 반환하지 않고 피드백 재시도하는 흐름 검증
    @Test
    @DisplayName("필요량 상한 초과 응답의 피드백 재시도")
    void 필요량_상한_초과_응답의_피드백_재시도() {
        var output = data.plan(2);
        var amount = (ObjectNode) output.path("days")
                .path(0)
                .path("dishes")
                .path(0)
                .path("ingredients")
                .path(0);
        amount.put("quantity", 100000);
        when(client.generate(any(), any())).thenReturn(
                new OpenAiResponse(output.toString(), "test-model", null),
                validOutput()
        );

        assertThat(service.generate(data.input(2)).days()).hasSize(5);

        ArgumentCaptor<OpenAiRequest> requests = ArgumentCaptor.forClass(OpenAiRequest.class);
        verify(client, times(2)).generate(requests.capture(), any());
        var feedback = data.mapper.readTree(requests.getAllValues().get(1).input())
                .path("validationFeedback");
        assertThat(feedback.path("previousOutput").asString()).isEqualTo(output.toString());
        assertThat(feedback.path("errors").toString()).contains("99,999");
    }

    // 일시 오류만 같은 요청으로 추가 호출하는 기존 Client 정책 확인
    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"RATE_LIMITED", "SERVER_ERROR", "NETWORK_ERROR", "TIMEOUT", "INVALID_RESPONSE"})
    @DisplayName("재시도 가능한 통신 실패의 두 번째 성공")
    void 재시도_가능한_통신_실패의_두_번째_성공(Reason reason) {
        when(client.generate(any(), any())).thenThrow(new AiGenerationException(reason)).thenReturn(validOutput());
        assertThat(service.generate(data.input(2)).days()).hasSize(5);
        ArgumentCaptor<OpenAiRequest> requests = ArgumentCaptor.forClass(OpenAiRequest.class);
        verify(client, times(2)).generate(requests.capture(), any());
        assertThat(requests.getAllValues().get(1)).isSameAs(requests.getAllValues().get(0));
    }

    // 재시도로 복구되지 않는 실패의 즉시 전달 확인
    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"CONFIGURATION", "INVALID_REQUEST", "AUTHENTICATION", "QUOTA_EXCEEDED",
            "LOCAL_CAPACITY", "REFUSAL", "INCOMPLETE", "VALIDATION_FAILED"})
    @DisplayName("재시도 불가 실패의 단일 호출과 원인 유지")
    void 재시도_불가_실패의_단일_호출과_원인_유지(Reason reason) {
        when(client.generate(any(), any())).thenThrow(new AiGenerationException(reason));
        failure(reason);
        verify(client).generate(any(), any());
    }

    // 통신 실패 뒤 검증 실패가 발생해도 세 번째 호출을 만들지 않는 합산 확인
    @Test
    @DisplayName("통신 실패와 검증 실패의 호출 횟수 합산")
    void 통신_실패와_검증_실패의_호출_횟수_합산() {
        when(client.generate(any(), any())).thenThrow(new AiGenerationException(Reason.NETWORK_ERROR))
                .thenReturn(invalidOutput());
        failure(Reason.VALIDATION_FAILED);
        verify(client, times(2)).generate(any(), any());
    }

    // 피드백 요청의 통신 실패도 같은 추가 호출 기회 안에서 종료 확인
    @Test
    @DisplayName("검증 실패와 통신 실패의 호출 횟수 합산")
    void 검증_실패와_통신_실패의_호출_횟수_합산() {
        when(client.generate(any(), any())).thenReturn(invalidOutput())
                .thenThrow(new AiGenerationException(Reason.SERVER_ERROR));
        failure(Reason.SERVER_ERROR);
        verify(client, times(2)).generate(any(), any());
    }

    // 두 번의 검증 실패가 최종 검증 실패 원인으로 전달되는지 확인
    @Test
    @DisplayName("두 번의 검증 실패 후 최종 실패 전달")
    void 두_번의_검증_실패_후_최종_실패_전달() {
        when(client.generate(any(), any())).thenReturn(invalidOutput());
        failure(Reason.VALIDATION_FAILED);
        verify(client, times(2)).generate(any(), any());
    }

    // 첫 호출과 검증에서 쓴 시간을 다음 호출의 대기 한도에서 차감 확인
    @Test
    @DisplayName("호출과 검증 시간을 차감한 두 번째 제한시간")
    void 호출과_검증_시간을_차감한_두_번째_제한시간() {
        when(client.generate(any(), any())).thenAnswer(invocation -> {
            nanos.addAndGet(Duration.ofSeconds(20).toNanos());
            return invalidOutput();
        }).thenReturn(validOutput());
        doAnswer(invocation -> {
            nanos.addAndGet(Duration.ofSeconds(10).toNanos());
            return invocation.callRealMethod();
        }).when(validation).validate(any(), any());
        service.generate(data.input(2));
        ArgumentCaptor<Duration> timeouts = ArgumentCaptor.forClass(Duration.class);
        verify(client, times(2)).generate(any(), timeouts.capture());
        assertThat(timeouts.getAllValues()).containsExactly(Duration.ofSeconds(180), Duration.ofSeconds(150));
    }

    // 제공자가 요청한 대기까지 전체 경과시간에 합산 확인
    @Test
    @DisplayName("재시도 대기 후 줄어든 호출 제한시간")
    void 재시도_대기_후_줄어든_호출_제한시간() {
        when(client.generate(any(), any()))
                .thenThrow(new AiGenerationException(Reason.RATE_LIMITED, Duration.ofSeconds(7)))
                .thenReturn(validOutput());
        service.generate(data.input(2));
        assertThat(waits).containsExactly(Duration.ofSeconds(7));
        ArgumentCaptor<Duration> timeouts = ArgumentCaptor.forClass(Duration.class);
        verify(client, times(2)).generate(any(), timeouts.capture());
        assertThat(timeouts.getAllValues()).containsExactly(Duration.ofSeconds(180), Duration.ofSeconds(173));
    }

    // 남은 시간 이상의 대기를 축소하거나 무시한 재시도 방지 확인
    @Test
    @DisplayName("전체 시간을 소진하는 재시도 대기의 거부")
    void 전체_시간을_소진하는_재시도_대기의_거부() {
        when(client.generate(any(), any()))
                .thenThrow(new AiGenerationException(Reason.RATE_LIMITED, Duration.ofDays(1)));
        failure(Reason.TIMEOUT);
        assertThat(waits).isEmpty();
        verify(client).generate(any(), any());
    }

    // 프롬프트를 만드는 시간도 전체 기한에 포함되는지 확인
    @Test
    @DisplayName("최초 프롬프트 구성 중 제한 만료의 호출 방지")
    void 최초_프롬프트_구성_중_제한_만료의_호출_방지() {
        doAnswer(invocation -> {
            nanos.set(Duration.ofSeconds(180).toNanos());
            return invocation.callRealMethod();
        }).when(prompt).createRequest(any());
        failure(Reason.TIMEOUT);
        verifyNoInteractions(client);
    }

    // 호출에 할당한 전체 시간을 소진하면 추가 시도 없이 종료 확인
    @Test
    @DisplayName("첫 호출의 전체 기한 소진 후 재시도 방지")
    void 첫_호출의_전체_기한_소진_후_재시도_방지() {
        when(client.generate(any(), any())).thenAnswer(invocation -> {
            nanos.set(Duration.ofSeconds(180).toNanos());
            throw new AiGenerationException(Reason.TIMEOUT);
        });
        failure(Reason.TIMEOUT);
        verify(client).generate(any(), any());
    }

    // 정상 응답의 검증이 끝나는 시점까지 전체 기한 적용 확인
    @Test
    @DisplayName("정상 응답의 최종 검증 중 기한 만료 거부")
    void 정상_응답의_최종_검증_중_기한_만료_거부() {
        when(client.generate(any(), any())).thenReturn(validOutput());
        doAnswer(invocation -> {
            nanos.set(Duration.ofSeconds(180).toNanos());
            return invocation.callRealMethod();
        }).when(validation).validate(any(), any());
        failure(Reason.TIMEOUT);
    }

    // 대기가 예상보다 길어지면 두 번째 호출 전에 기한 재확인
    @Test
    @DisplayName("재시도 대기 중 기한 만료의 추가 호출 방지")
    void 재시도_대기_중_기한_만료의_추가_호출_방지() {
        when(client.generate(any(), any())).thenThrow(new AiGenerationException(Reason.RATE_LIMITED, Duration.ofSeconds(1)));
        var delayed = new AiMealPlanGenerationService(
                client,
                prompt,
                validation,
                nanos::get,
                duration -> nanos.set(Duration.ofSeconds(180).toNanos())
        );
        assertReason(() -> delayed.generate(data.input(2)), Reason.TIMEOUT);
        verify(client).generate(any(), any());
    }

    // 이미 중단된 요청의 외부 호출 방지와 중단 상태 보존 확인
    @Test
    @DisplayName("시작 전 중단 상태의 호출 방지")
    void 시작_전_중단_상태의_호출_방지() {
        Thread.currentThread().interrupt();
        failure(Reason.INTERRUPTED);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        verifyNoInteractions(client);
    }

    // Client가 전달한 중단 실패를 생성 Service에서도 중단 상태로 보존 확인
    @Test
    @DisplayName("Client 중단 실패의 추가 호출 방지와 중단 상태 복원")
    void Client_중단_실패의_추가_호출_방지와_중단_상태_복원() {
        when(client.generate(any(), any())).thenThrow(new AiGenerationException(Reason.INTERRUPTED));
        failure(Reason.INTERRUPTED);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        verify(client).generate(any(), any());
    }

    // 대기 중 중단된 요청이 다음 호출로 진행되지 않는지 확인
    @Test
    @DisplayName("대기 중 중단의 추가 호출 방지")
    void 대기_중_중단의_추가_호출_방지() {
        when(client.generate(any(), any())).thenThrow(new AiGenerationException(Reason.RATE_LIMITED, Duration.ofSeconds(1)));
        var interrupted = new AiMealPlanGenerationService(
                client,
                prompt,
                validation,
                nanos::get,
                duration -> Thread.currentThread().interrupt()
        );
        assertReason(() -> interrupted.generate(data.input(2)), Reason.INTERRUPTED);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        verify(client).generate(any(), any());
    }

    // 입력 오류가 외부 유료 호출 전에 거부되는지 확인
    @Test
    @DisplayName("잘못된 입력의 외부 호출 방지")
    void 잘못된_입력의_외부_호출_방지() {
        assertThatThrownBy(() -> service.generate(null)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(client);
    }

    // 현재 규칙을 통과하는 기존 응답 구성
    private OpenAiResponse validOutput() {
        return new OpenAiResponse(data.plan(2).toString(), "test-model", null);
    }

    // 필수 필드가 없는 응답 구성
    private OpenAiResponse invalidOutput() {
        return new OpenAiResponse("{}", "test-model", null);
    }

    // 기본 생성 흐름의 실패 원인 확인
    private void failure(Reason reason) {
        assertReason(() -> service.generate(data.input(2)), reason);
    }

    // 예외 원문의 개인정보 없이 분류된 실패 원인 단정
    private void assertReason(Runnable action, Reason reason) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AiGenerationException.class,
                exception -> assertThat(exception.getReason()).isEqualTo(reason));
    }
}
