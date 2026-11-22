package com.dosirock.external.ai.service;

import com.dosirock.external.ai.OpenAiClient;
import com.dosirock.external.ai.dto.AiValidationResult;
import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.external.ai.dto.OpenAiResponse;
import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.external.ai.exception.AiGenerationException.Reason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// 메뉴 종류와 무관한 AI 재시도와 피드백 및 전체 제한시간 검증
class AiGenerationServiceTest {

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final OpenAiClient client = mock(OpenAiClient.class);
    private final OpenAiRequest original = new OpenAiRequest(
            "입력 내용을 유지하는 지침",
            "{\"previousPlan\":{\"days\":[]},\"dayOfWeek\":\"WEDNESDAY\"}",
            "test_response",
            mapper.createObjectNode().put("type", "object")
    );
    @SuppressWarnings("unchecked")
    private final Supplier<OpenAiRequest> requestFactory = mock(Supplier.class);
    @SuppressWarnings("unchecked")
    private final Function<String, AiValidationResult<String>> validation = mock(Function.class);
    private final AtomicLong nanos = new AtomicLong();
    private final List<Duration> waits = new ArrayList<>();
    private final AiGenerationService service = new AiGenerationService(
            client,
            mapper,
            nanos::get,
            duration -> {
                waits.add(duration);
                nanos.addAndGet(duration.toNanos());
            }
    );

    // 정상 요청과 응답 검증 함수의 기본 동작 구성
    @BeforeEach
    void 요청과_검증_함수_구성() {
        when(requestFactory.get()).thenReturn(original);
        when(validation.apply(any())).thenAnswer(invocation -> validateResponse(invocation.getArgument(0)));
    }

    // 다른 테스트에 영향을 주지 않는 중단 상태 정리
    @AfterEach
    void 중단_상태_정리() {
        Thread.interrupted();
    }

    // 운영 생성자의 시간 측정으로도 최초 정상 결과의 단일 호출 확인
    @Test
    @DisplayName("최초 정상 응답의 단일 호출과 반환")
    void 최초_정상_응답의_단일_호출과_반환() {
        when(client.generate(any(), any())).thenReturn(validOutput());

        var result = new AiGenerationService(client, mapper).generate(requestFactory, validation);

        assertThat(result).isEqualTo("valid");
        verify(client).generate(any(), any());
    }

    // 재시도 가능한 통신 오류 발생 시 동일 요청으로 추가 호출 검증
    @ParameterizedTest
    @EnumSource(
            value = Reason.class,
            names = {
                    "RATE_LIMITED",
                    "SERVER_ERROR",
                    "NETWORK_ERROR",
                    "TIMEOUT",
                    "INVALID_RESPONSE"
            }
    )
    @DisplayName("재시도 가능한 통신 실패의 두 번째 성공")
    void 재시도_가능한_통신_실패의_두_번째_성공(Reason reason) {
        when(client.generate(any(), any()))
                .thenThrow(new AiGenerationException(reason))
                .thenReturn(validOutput());

        assertThat(generate()).isEqualTo("valid");

        ArgumentCaptor<OpenAiRequest> requests = ArgumentCaptor.forClass(OpenAiRequest.class);
        verify(client, times(2)).generate(requests.capture(), any());
        assertThat(requests.getAllValues().get(1)).isSameAs(requests.getAllValues().get(0));
    }

    // 재시도로 복구되지 않는 실패의 즉시 전달 확인
    @ParameterizedTest
    @EnumSource(
            value = Reason.class,
            names = {
                    "CONFIGURATION",
                    "INVALID_REQUEST",
                    "AUTHENTICATION",
                    "QUOTA_EXCEEDED",
                    "LOCAL_CAPACITY",
                    "REFUSAL",
                    "INCOMPLETE",
                    "VALIDATION_FAILED"
            }
    )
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
            return validateResponse(invocation.getArgument(0));
        }).when(validation).apply(any());
        generate();
        ArgumentCaptor<Duration> timeouts = ArgumentCaptor.forClass(Duration.class);
        verify(client, times(2)).generate(any(), timeouts.capture());
        assertThat(timeouts.getAllValues()).containsExactly(Duration.ofSeconds(180), Duration.ofSeconds(150));
    }

    // AI 서버가 안내한 재시도 대기시간의 합산 검증
    @Test
    @DisplayName("재시도 대기 후 줄어든 호출 제한시간")
    void 재시도_대기_후_줄어든_호출_제한시간() {
        when(client.generate(any(), any()))
                .thenThrow(new AiGenerationException(Reason.RATE_LIMITED, Duration.ofSeconds(7)))
                .thenReturn(validOutput());
        generate();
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
            return original;
        }).when(requestFactory).get();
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
            return validateResponse(invocation.getArgument(0));
        }).when(validation).apply(any());
        failure(Reason.TIMEOUT);
    }

    // 대기가 예상보다 길어지면 두 번째 호출 전에 기한 재확인
    @Test
    @DisplayName("재시도 대기 중 기한 만료의 추가 호출 방지")
    void 재시도_대기_중_기한_만료의_추가_호출_방지() {
        when(client.generate(any(), any()))
                .thenThrow(new AiGenerationException(
                        Reason.RATE_LIMITED,
                        Duration.ofSeconds(1)
                ));
        var delayed = new AiGenerationService(
                client,
                mapper,
                nanos::get,
                duration -> nanos.set(Duration.ofSeconds(180).toNanos())
        );
        assertReason(() -> delayed.generate(requestFactory, validation), Reason.TIMEOUT);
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
        when(client.generate(any(), any()))
                .thenThrow(new AiGenerationException(
                        Reason.RATE_LIMITED,
                        Duration.ofSeconds(1)
                ));
        var interrupted = new AiGenerationService(
                client,
                mapper,
                nanos::get,
                duration -> Thread.currentThread().interrupt()
        );
        assertReason(() -> interrupted.generate(requestFactory, validation), Reason.INTERRUPTED);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        verify(client).generate(any(), any());
    }

    // 첫 요청을 변경하지 않고 지침과 응답 형식 및 부가 입력을 유지하는 피드백 검증
    @Test
    @DisplayName("검증 피드백 추가와 최초 요청 및 응답 형식 유지")
    void 검증_피드백_추가와_최초_요청_및_응답_형식_유지() {
        when(client.generate(any(), any())).thenReturn(invalidOutput(), validOutput());

        assertThat(generate()).isEqualTo("valid");

        ArgumentCaptor<OpenAiRequest> requests = ArgumentCaptor.forClass(OpenAiRequest.class);
        verify(client, times(2)).generate(requests.capture(), any());
        OpenAiRequest retried = requests.getAllValues().get(1);
        ObjectNode input = (ObjectNode) mapper.readTree(retried.input());
        var feedback = input.path("validationFeedback");
        assertThat(feedback.path("previousOutput").asString()).isEqualTo("{}");
        assertThat(feedback.path("errors").get(0).asString()).isEqualTo("응답 형식 오류");
        input.remove("validationFeedback");
        assertThat(input).isEqualTo(mapper.readTree(original.input()));
        assertThat(retried.instructions()).isEqualTo(original.instructions());
        assertThat(retried.schemaName()).isEqualTo(original.schemaName());
        assertThat(retried.schema()).isSameAs(original.schema());
        assertThat(requests.getAllValues().get(0)).isSameAs(original);
        assertThat(mapper.readTree(original.input()).has("validationFeedback")).isFalse();
        verify(requestFactory).get();
    }

    // 오류 목록을 복사하고 응답과 오류를 함께 확인하는 공통 결과 검증
    @Test
    @DisplayName("검증 결과의 오류 목록 복사와 성공 판정")
    void 검증_결과의_오류_목록_복사와_성공_판정() {
        List<String> errors = new ArrayList<>(List.of("오류"));
        var invalid = new AiValidationResult<>(42, errors);
        errors.clear();

        assertThat(invalid.errors()).containsExactly("오류");
        assertThat(invalid.isValid()).isFalse();
        assertThat(new AiValidationResult<>(null, List.of()).isValid()).isFalse();
        assertThat(new AiValidationResult<>(42, List.of()).isValid()).isTrue();
        assertThatThrownBy(() -> invalid.errors().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    // 고정 입력으로 공통 생성 처리 실행
    private String generate() {
        return service.generate(requestFactory, validation);
    }

    // 정상 문자열과 잘못된 응답을 구분하는 테스트용 검증 결과
    private AiValidationResult<String> validateResponse(String output) {
        return "valid".equals(output)
                ? new AiValidationResult<>(output, List.of())
                : new AiValidationResult<>(null, List.of("응답 형식 오류"));
    }

    // 검증을 통과하는 응답 구성
    private OpenAiResponse validOutput() {
        return new OpenAiResponse("valid", "test-model", null);
    }

    // 피드백 재시도 대상 응답 구성
    private OpenAiResponse invalidOutput() {
        return new OpenAiResponse("{}", "test-model", null);
    }

    // 기본 생성 흐름의 실패 원인 확인
    private void failure(Reason reason) {
        assertReason(this::generate, reason);
    }

    // 내부 오류 내용 대신 분류된 실패 원인 단정
    private void assertReason(Runnable action, Reason reason) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(
                AiGenerationException.class,
                exception -> assertThat(exception.getReason()).isEqualTo(reason)
        );
    }
}
