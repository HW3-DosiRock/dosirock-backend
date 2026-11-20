package com.dosirock.mealplan.service;

import com.dosirock.external.ai.OpenAiClient;
import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.external.ai.dto.OpenAiResponse;
import com.dosirock.external.ai.service.AiGenerationService;
import com.dosirock.mealplan.dto.AiMealPlanDayRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.node.ObjectNode;

import java.time.DayOfWeek;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// 주간 계획과 요일별 계획의 요청 구성 및 공통 생성 처리 연결 검증
class AiMealPlanGenerationServiceTest {

    private final WeeklyTestData data = new WeeklyTestData();
    private final OpenAiClient client = mock(OpenAiClient.class);
    private final AiMealPlanPromptService prompt = spy(data.prompt);
    private final AiMealPlanValidationService validation = spy(data.validation);
    private final AiMealPlanGenerationService service = new AiMealPlanGenerationService(
            new AiGenerationService(client, data.mapper),
            prompt,
            validation
    );

    // 다른 테스트에 영향을 주지 않는 중단 상태와 검증 자원 정리
    @AfterEach
    void 자원과_중단_상태_정리() {
        Thread.interrupted();
        data.close();
    }

    // 공통 생성 처리를 이용한 최초 정상 결과의 단일 호출 확인
    @Test
    @DisplayName("최초 정상 응답의 단일 호출과 반환")
    void 최초_정상_응답의_단일_호출과_반환() {
        when(client.generate(any(), any())).thenReturn(validOutput());

        var result = service.generate(data.input(2));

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

    // 입력 오류가 외부 유료 호출 전에 거부되는지 확인
    @Test
    @DisplayName("잘못된 입력의 외부 호출 방지")
    void 잘못된_입력의_외부_호출_방지() {
        assertThatThrownBy(() -> service.generate(null)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(client);
    }

    // 기존 메뉴가 일부 재사용돼도 변경 조건을 만족한 주간 계획 결과는 허용하는지 검증
    @Test
    @DisplayName("주간 계획 다시 제안의 기존 구성 전달과 메뉴 재사용 허용")
    void 주간_계획_다시_제안의_기존_구성_전달과_메뉴_재사용_허용() {
        when(client.generate(any(), any())).thenReturn(validOutput());

        var result = service.regenerate(data.input(2), data.response(2));

        assertThat(result.days()).hasSize(5);
        ArgumentCaptor<OpenAiRequest> requests = ArgumentCaptor.forClass(OpenAiRequest.class);
        verify(client).generate(requests.capture(), any());
        assertThat(data.mapper.readTree(requests.getValue().input()).has("previousPlan")).isTrue();
        verify(prompt).createRegenerationRequest(any(), any());
    }

    // 월~금 각각의 하루 응답을 생성하고 다른 요일은 원본 그대로 합치는지 검증
    @ParameterizedTest
    @EnumSource(value = DayOfWeek.class, names = {"MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY"})
    @DisplayName("월요일부터 금요일까지의 생성과 다른 요일 유지")
    void 월요일부터_금요일까지의_생성과_다른_요일_유지(DayOfWeek dayOfWeek) {
        var input = data.dayRequest(2, dayOfWeek);
        when(client.generate(any(), any())).thenReturn(new OpenAiResponse(
                data.replacementDay(2, dayOfWeek).toString(),
                "test-model",
                null
        ));

        var result = service.generateDay(input);

        assertThat(result.days()).hasSize(5);
        for (int index = 0; index < 5; index++) {
            if (index != dayOfWeek.getValue() - 1) {
                assertThat(result.days().get(index)).isEqualTo(input.previousPlan().days().get(index));
            }
        }
        verify(client).generate(any(), any());
    }

    // 기존 메뉴 재사용 실패의 피드백에서도 유지할 요일과 제외 목록 및 하루 스키마 보존 검증
    @Test
    @DisplayName("요일별 검증 실패의 피드백과 입력 맥락 유지")
    void 요일별_검증_실패의_피드백과_입력_맥락_유지() {
        when(client.generate(any(), any())).thenReturn(
                new OpenAiResponse(data.plan(2).path("days").get(0).toString(), "test-model", null),
                new OpenAiResponse(data.replacementDay(2, DayOfWeek.MONDAY).toString(), "test-model", null)
        );

        assertThat(service.generateDay(data.dayRequest(2, DayOfWeek.MONDAY)).days()).hasSize(5);

        ArgumentCaptor<OpenAiRequest> requests = ArgumentCaptor.forClass(OpenAiRequest.class);
        verify(client, times(2)).generate(requests.capture(), any());
        OpenAiRequest first = requests.getAllValues().get(0);
        OpenAiRequest second = requests.getAllValues().get(1);
        ObjectNode retried = (ObjectNode) data.mapper.readTree(second.input());
        assertThat(retried.path("validationFeedback")
                .path("errors").toString()).contains("재사용");
        retried.remove("validationFeedback");
        assertThat(retried).isEqualTo(data.mapper.readTree(first.input()));
        assertThat(second.schemaName()).isEqualTo("daily_meal_plan");
        assertThat(second.schema()).isEqualTo(first.schema());
        verify(prompt).createDayRequest(any());
    }

    // 기존 구성이나 대상 요일이 잘못된 요청을 유료 통신 전에 거부하는지 검증
    @Test
    @DisplayName("다시 제안 입력 오류의 외부 호출 방지")
    void 다시_제안_입력_오류의_외부_호출_방지() {
        assertThatThrownBy(() -> service.regenerate(data.input(2), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.generateDay(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.generateDay(
                new AiMealPlanDayRequest(
                        data.input(2),
                        data.response(2),
                        DayOfWeek.SUNDAY
                )
        ))
                .isInstanceOf(IllegalArgumentException.class);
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
}
