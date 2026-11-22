package com.dosirock.recipe.service;

import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.external.ai.exception.AiGenerationException.Reason;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.price.domain.CostEstimationStatus;
import com.dosirock.recipe.dto.AiRecipeRequest;
import com.dosirock.recipe.dto.AiRecipeResponse;
import com.dosirock.recipe.dto.RecipeResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// DB와 유료 호출 없이 저장본 재사용과 생성 연결, 오류 변환과 메뉴별 진행 관리 검증
class RecipeServiceTest {

    private final RecipeStorageService storage = mock(RecipeStorageService.class);
    private final AiRecipeGenerationService generation = mock(AiRecipeGenerationService.class);
    private final RecipeService service = new RecipeService(storage, generation);
    private final UUID session = UUID.randomUUID();
    private final AiRecipeRequest input = new AiRecipeRequest("달걀국", List.of());
    private final AiRecipeResponse generated = new AiRecipeResponse(
            AiRecipeResponse.Status.OK,
            null,
            List.of(new AiRecipeResponse.Step("달걀을 익힌다.", List.of(1L)))
    );
    private final RecipeResponse response = new RecipeResponse(
            1L,
            "달걀국",
            List.of(),
            List.of(),
            BigDecimal.ZERO,
            CostEstimationStatus.COMPLETE,
            List.of()
    );

    // 저장본은 생성 진행 등록과 AI 호출 없이 반환
    @Test
    @DisplayName("저장된 레시피의 AI 미호출과 재사용")
    void 저장된_레시피의_AI_미호출과_재사용() {
        when(storage.findSaved(1L, session, 1L)).thenReturn(Optional.of(response));

        var result = service.getOrCreate(1L, session, 1L);

        assertThat(result.created()).isFalse();
        assertThat(result.response()).isSameAs(response);
        verifyNoInteractions(generation);
        verify(storage, never()).prepare(any(), any(), any());
    }

    // 처음 확보한 메뉴 입력과 검증 결과를 그대로 저장까지 전달
    @Test
    @DisplayName("AI 입력 확보와 신규 저장 결과 연결")
    void AI_입력_확보와_신규_저장_결과_연결() {
        준비();
        when(generation.generate(input)).thenReturn(generated);
        when(storage.save(1L, session, 1L, generated))
                .thenReturn(new RecipeService.RecipeResult(response, true));

        var result = service.getOrCreate(1L, session, 1L);

        assertThat(result.created()).isTrue();
        assertThat(result.response()).isSameAs(response);
        verify(storage).save(1L, session, 1L, generated);
    }

    // 진행 등록 직전 다른 요청이 저장한 결과는 AI 없이 재사용
    @Test
    @DisplayName("입력 확보 시 발견한 저장본의 재사용")
    void 입력_확보_시_발견한_저장본의_재사용() {
        when(storage.prepare(1L, session, 1L))
                .thenReturn(new RecipeStorageService.Preparation(null, response));

        assertThat(service.getOrCreate(1L, session, 1L).created()).isFalse();

        verifyNoInteractions(generation);
    }

    // 소유 확인 실패는 진행 등록과 AI 호출 전에 종료
    @Test
    @DisplayName("소유하지 않은 메뉴의 외부 호출 방지")
    void 소유하지_않은_메뉴의_외부_호출_방지() {
        when(storage.findSaved(1L, session, 1L))
                .thenThrow(new BusinessException(ErrorCode.MEALPLAN_MENU_NOT_FOUND));

        assertThat(assertThrows(BusinessException.class, () ->
                service.getOrCreate(1L, session, 1L)).getErrorCode())
                .isEqualTo(ErrorCode.MEALPLAN_MENU_NOT_FOUND);
        verifyNoInteractions(generation);
    }

    // 정상적인 작성 불가 응답은 빈 레시피로 저장하지 않음
    @Test
    @DisplayName("작성 불가 응답의 저장 방지")
    void 작성_불가_응답의_저장_방지() {
        준비();
        when(generation.generate(input)).thenReturn(new AiRecipeResponse(
                AiRecipeResponse.Status.UNABLE,
                "작성 불가",
                List.of()
        ));

        assertThat(assertThrows(BusinessException.class, () ->
                service.getOrCreate(1L, session, 1L)).getErrorCode())
                .isEqualTo(ErrorCode.RECIPE_GENERATION_FAILED);
        verify(storage, never()).save(any(), any(), any(), any());
    }

    // 내부 실패 원인은 공개 오류로만 변환하고 실패 후 같은 메뉴 재시도 허용
    @ParameterizedTest
    @EnumSource(Reason.class)
    @DisplayName("AI 실패 사유별 공개 오류와 진행 상태 해제")
    void AI_실패_사유별_공개_오류와_진행_상태_해제(Reason reason) {
        준비();
        when(generation.generate(input)).thenThrow(new AiGenerationException(reason)).thenReturn(generated);
        when(storage.save(1L, session, 1L, generated))
                .thenReturn(new RecipeService.RecipeResult(response, true));

        var exception = assertThrows(BusinessException.class, () -> service.getOrCreate(1L, session, 1L));

        ErrorCode expected = switch (reason) {
            case TIMEOUT -> ErrorCode.RECIPE_GENERATION_TIMEOUT;
            case SERVER_ERROR, NETWORK_ERROR, RATE_LIMITED, LOCAL_CAPACITY, INTERRUPTED ->
                    ErrorCode.RECIPE_GENERATION_UNAVAILABLE;
            case VALIDATION_FAILED, INVALID_RESPONSE, REFUSAL, INCOMPLETE -> ErrorCode.RECIPE_GENERATION_FAILED;
            default -> ErrorCode.INTERNAL_SERVER_ERROR;
        };
        assertThat(exception.getErrorCode()).isEqualTo(expected);
        assertThat(exception.getMessage()).isEqualTo(expected.getMessage());
        assertThat(service.getOrCreate(1L, session, 1L).created()).isTrue();
    }

    // 저장 실패나 준비 실패 뒤에도 진행 상태를 남기지 않는지 검증
    @Test
    @DisplayName("입력 확보와 저장 실패 이후 재시도 허용")
    void 입력_확보와_저장_실패_이후_재시도_허용() {
        준비();
        when(storage.prepare(1L, session, 1L)).thenThrow(new IllegalStateException("준비 실패"))
                .thenReturn(new RecipeStorageService.Preparation(input, null));
        when(generation.generate(input)).thenReturn(generated);
        when(storage.save(1L, session, 1L, generated)).thenThrow(new IllegalStateException("저장 실패"))
                .thenReturn(new RecipeService.RecipeResult(response, true));

        assertThrows(IllegalStateException.class, () -> service.getOrCreate(1L, session, 1L));
        assertThrows(IllegalStateException.class, () -> service.getOrCreate(1L, session, 1L));
        assertThat(service.getOrCreate(1L, session, 1L).created()).isTrue();
    }

    // 같은 메뉴만 중복 생성을 막고 다른 메뉴 생성은 허용
    @Test
    @DisplayName("동일 메뉴의 동시 요청 거부와 다른 메뉴 독립 처리")
    void 동일_메뉴의_동시_요청_거부와_다른_메뉴_독립_처리() throws Exception {
        준비();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        when(generation.generate(input)).thenAnswer(invocation -> {
            started.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return generated;
        });
        when(storage.save(eq(1L), eq(session), eq(1L), any()))
                .thenReturn(new RecipeService.RecipeResult(response, true));
        when(storage.prepare(1L, session, 2L))
                .thenReturn(new RecipeStorageService.Preparation(null, response));
        try {
            var first = executor.submit(() -> service.getOrCreate(1L, session, 1L));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(assertThrows(BusinessException.class, () ->
                    service.getOrCreate(1L, session, 1L)).getErrorCode())
                    .isEqualTo(ErrorCode.RECIPE_GENERATION_IN_PROGRESS);
            assertThat(service.getOrCreate(1L, session, 2L).created()).isFalse();
            release.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS).created()).isTrue();
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    // 외부 호출 없이 사용할 고정 입력과 미저장 상태 준비
    private void 준비() {
        when(storage.prepare(1L, session, 1L))
                .thenReturn(new RecipeStorageService.Preparation(input, null));
    }
}
