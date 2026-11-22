package com.dosirock.recipe.service;

import com.dosirock.external.ai.OpenAiClient;
import com.dosirock.external.ai.dto.OpenAiRequest;
import com.dosirock.external.ai.dto.OpenAiResponse;
import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.external.ai.exception.AiGenerationException.Reason;
import com.dosirock.external.ai.service.AiGenerationService;
import com.dosirock.recipe.RecipeTestData;
import com.dosirock.recipe.dto.AiRecipeResponse.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// 실제 유료 호출 없이 상세 조리법의 공통 생성 처리와 작성 불가 및 재시도 연결 검증
class AiRecipeGenerationServiceTest {

    private final RecipeTestData data = new RecipeTestData();
    private final OpenAiClient client = mock(OpenAiClient.class);
    private final AiRecipePromptService prompt = spy(data.prompt);
    private final AiRecipeGenerationService service = new AiRecipeGenerationService(
            new AiGenerationService(client, data.mapper),
            prompt,
            data.validation
    );

    // 입력 검증에 사용한 ValidatorFactory 자원 정리
    @AfterEach
    void 자원_정리() {
        data.close();
    }

    // 메뉴 종류와 무관하게 기존 공통 생성 처리로 정상 조리법 반환 검증
    @ParameterizedTest
    @ValueSource(strings = {"meat", "soup"})
    @DisplayName("국과 조리 요리의 단일 호출과 정상 결과 반환")
    void 국과_조리_요리의_단일_호출과_정상_결과_반환(String id) {
        when(client.generate(any(), any())).thenReturn(output(data.output(id).toString()));

        var result = service.generate(data.input(id));

        assertThat(result.status()).isEqualTo(Status.OK);
        assertThat(result.steps()).isNotEmpty();
        verify(client).generate(any(), any());
        verify(prompt).createRequest(any());
    }

    // 작성 불가 응답은 유효한 결과로 반환하여 추가 유료 호출 방지 검증
    @Test
    @DisplayName("정상 작성 불가 응답의 단일 호출과 결과 반환")
    void 정상_작성_불가_응답의_단일_호출과_결과_반환() {
        when(client.generate(any(), any())).thenReturn(output(작성_불가()));

        var result = service.generate(data.input("meat"));

        assertThat(result.status()).isEqualTo(Status.UNABLE);
        assertThat(result.reason()).isEqualTo("입력 재료로 작성할 수 없습니다.");
        verify(client).generate(any(), any());
    }

    // 검증 실패 때만 피드백을 추가하고 최초 메뉴 입력과 지침 및 허용 ID 유지 검증
    @Test
    @DisplayName("조리법 검증 실패의 피드백 재시도와 최초 입력 유지")
    void 조리법_검증_실패의_피드백_재시도와_최초_입력_유지() {
        when(client.generate(any(), any())).thenReturn(output("{}"), output(data.output("meat").toString()));

        assertThat(service.generate(data.input("meat")).status()).isEqualTo(Status.OK);

        ArgumentCaptor<OpenAiRequest> requests = ArgumentCaptor.forClass(OpenAiRequest.class);
        verify(client, times(2)).generate(requests.capture(), any());
        OpenAiRequest first = requests.getAllValues().get(0);
        OpenAiRequest second = requests.getAllValues().get(1);
        ObjectNode input = (ObjectNode) data.mapper.readTree(second.input());
        assertThat(input.path("validationFeedback")
                .path("previousOutput").asString()).isEqualTo("{}");
        assertThat(input.path("validationFeedback")
                .path("errors").size()).isPositive();
        input.remove("validationFeedback");
        assertThat(input).isEqualTo(data.mapper.readTree(first.input()));
        assertThat(second.instructions()).isEqualTo(first.instructions());
        assertThat(second.schema()).isEqualTo(first.schema());
        assertThat(second.schemaName()).isEqualTo(first.schemaName());
        verify(prompt).createRequest(any());
    }

    // 작성 불가 응답의 형식이 잘못된 경우에는 검증 실패로 재시도하는지 확인
    @Test
    @DisplayName("잘못된 작성 불가 응답의 재시도와 정상 작성 불가 반환")
    void 잘못된_작성_불가_응답의_재시도와_정상_작성_불가_반환() {
        when(client.generate(any(), any())).thenReturn(
                output("{\"status\":\"UNABLE\",\"reason\":null,\"steps\":[]}"),
                output(작성_불가())
        );

        assertThat(service.generate(data.input("meat")).status()).isEqualTo(Status.UNABLE);

        verify(client, times(2)).generate(any(), any());
    }

    // 일시 통신 오류에는 검증 피드백 없이 같은 요청으로 재호출하는지 확인
    @Test
    @DisplayName("일시 통신 오류의 동일 요청 재시도")
    void 일시_통신_오류의_동일_요청_재시도() {
        when(client.generate(any(), any()))
                .thenThrow(new AiGenerationException(Reason.NETWORK_ERROR))
                .thenReturn(output(data.output("meat").toString()));

        assertThat(service.generate(data.input("meat")).status()).isEqualTo(Status.OK);

        ArgumentCaptor<OpenAiRequest> requests = ArgumentCaptor.forClass(OpenAiRequest.class);
        verify(client, times(2)).generate(requests.capture(), any());
        assertThat(requests.getAllValues().get(1)).isSameAs(requests.getAllValues().get(0));
    }

    // 두 응답이 모두 검증에 실패하면 공통 실패 원인을 반환하는지 확인
    @Test
    @DisplayName("두 번의 조리법 검증 실패와 공통 실패 안내")
    void 두_번의_조리법_검증_실패와_공통_실패_안내() {
        when(client.generate(any(), any())).thenReturn(output("{}"));

        assertThatThrownBy(() -> service.generate(data.input("meat")))
                .isInstanceOfSatisfying(
                        AiGenerationException.class,
                        exception -> {
                            assertThat(exception.getReason()).isEqualTo(Reason.VALIDATION_FAILED);
                            assertThat(exception.getMessage()).isEqualTo("AI 응답이 검증 기준을 충족하지 못했습니다.");
                        }
                );
        verify(client, times(2)).generate(any(), any());
    }

    // 통신 실패와 검증 실패가 별도 재시도 횟수를 만들지 않는지 확인
    @Test
    @DisplayName("조리법 통신 실패와 검증 실패의 호출 횟수 합산")
    void 조리법_통신_실패와_검증_실패의_호출_횟수_합산() {
        when(client.generate(any(), any()))
                .thenThrow(new AiGenerationException(Reason.SERVER_ERROR))
                .thenReturn(output("{}"));

        assertThatThrownBy(() -> service.generate(data.input("meat")))
                .isInstanceOfSatisfying(
                        AiGenerationException.class,
                        exception -> assertThat(exception.getReason()).isEqualTo(Reason.VALIDATION_FAILED)
                );
        verify(client, times(2)).generate(any(), any());
    }

    // 잘못된 메뉴 입력을 유료 통신 전에 거부하는지 확인
    @Test
    @DisplayName("잘못된 조리법 입력의 외부 호출 방지")
    void 잘못된_조리법_입력의_외부_호출_방지() {
        assertThatThrownBy(() -> service.generate(null)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(client);
    }

    // 정상 작성 불가 응답 구성
    private String 작성_불가() {
        return "{\"status\":\"UNABLE\",\"reason\":\"입력 재료로 작성할 수 없습니다.\",\"steps\":[]}";
    }

    // 인증 정보가 없는 모의 AI 출력 구성
    private OpenAiResponse output(String json) {
        return new OpenAiResponse(json, "test-model", null);
    }
}
