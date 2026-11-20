package com.dosirock.mealplan.service;

import com.dosirock.external.ai.exception.AiGenerationException.Reason;
import com.dosirock.external.ai.exception.AiGenerationException;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.mealplan.domain.MealPlanStatus;
import com.dosirock.mealplan.dto.AiMealPlanDayRequest;
import com.dosirock.mealplan.dto.AiMealPlanRequest;
import com.dosirock.mealplan.dto.AiMealPlanResponse;
import com.dosirock.mealplan.dto.CreateMealPlanRequest;
import com.dosirock.mealplan.dto.CurrentMealPlanResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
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
import static org.mockito.Mockito.when;

// DB와 유료 AI 호출 없이 생성 연결과 오류 변환 및 사용자별 진행 관리 검증
class MealPlanServiceTest {

    private final MealPlanStorageService storage = mock(MealPlanStorageService.class);
    private final AiMealPlanGenerationService generation = mock(AiMealPlanGenerationService.class);
    private final MealPlanService service = new MealPlanService(storage, generation);
    private final UUID session = UUID.randomUUID();
    private final CreateMealPlanRequest request = new CreateMealPlanRequest(List.of(), List.of(), false);
    private final AiMealPlanRequest input = new AiMealPlanRequest(
            LocalDate.of(2026, 11, 16),
            1,
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            false
    );
    private final MealPlanStorageService.GenerationSnapshot snapshot =
            new MealPlanStorageService.GenerationSnapshot(input, 3);
    private final AiMealPlanResponse generated = new AiMealPlanResponse(input.weekStartDate(), 1, List.of());

    // 입력과 생성 결과를 변경하지 않고 저장까지 전달하는 흐름 검증
    @Test
    @DisplayName("입력 확보와 AI 생성 및 저장 연결")
    void 입력_확보와_AI_생성_및_저장_연결() {
        when(storage.prepare(1L, session, request)).thenReturn(snapshot);
        when(generation.generate(input)).thenReturn(generated);
        when(storage.save(1L, session, snapshot, generated)).thenReturn(response());

        assertThat(service.create(1L, session, request)).isEqualTo(response());

        verify(storage).save(1L, session, snapshot, generated);
    }

    // 내부 원인 14개 모두 공개 오류로 변환하고 재요청이 가능한 진행 상태 복구 검증
    @ParameterizedTest
    @EnumSource(Reason.class)
    @DisplayName("AI 최종 실패의 공개 오류 변환과 진행 해제")
    void AI_최종_실패의_공개_오류_변환과_진행_해제(Reason reason) {
        when(storage.prepare(1L, session, request)).thenReturn(snapshot);
        when(generation.generate(input)).thenThrow(new AiGenerationException(reason)).thenReturn(generated);
        ErrorCode expected = switch (reason) {
            case TIMEOUT -> ErrorCode.MEALPLAN_GENERATION_TIMEOUT;
            case SERVER_ERROR, NETWORK_ERROR, RATE_LIMITED, LOCAL_CAPACITY, INTERRUPTED ->
                    ErrorCode.MEALPLAN_GENERATION_UNAVAILABLE;
            case VALIDATION_FAILED, INVALID_RESPONSE, REFUSAL, INCOMPLETE -> ErrorCode.MEALPLAN_GENERATION_FAILED;
            default -> ErrorCode.INTERNAL_SERVER_ERROR;
        };

        BusinessException exception = assertThrows(BusinessException.class, () -> service.create(1L, session, request));

        assertThat(exception.getErrorCode()).isEqualTo(expected);
        assertThat(exception.getMessage()).isEqualTo(expected.getMessage());
        assertThat(exception.getDetails()).isNull();
        verify(storage, never()).save(any(), any(), any(), any());
        service.create(1L, session, request);
        verify(storage).save(1L, session, snapshot, generated);
    }

    // 저장 예외가 나도 다음 생성 요청을 영구 차단하지 않는지 검증
    @Test
    @DisplayName("저장 실패 후 생성 진행 해제")
    void 저장_실패_후_생성_진행_해제() {
        when(storage.prepare(1L, session, request)).thenReturn(snapshot);
        when(generation.generate(input)).thenReturn(generated);
        when(storage.save(1L, session, snapshot, generated))
                .thenThrow(new IllegalStateException()).thenReturn(response());

        assertThrows(IllegalStateException.class, () -> service.create(1L, session, request));
        assertThat(service.create(1L, session, request)).isEqualTo(response());
    }

    // 같은 사용자의 두 번째 요청만 차단하고 다른 사용자의 생성은 허용
    @Test
    @DisplayName("동일 사용자 중복 생성 차단과 다른 사용자 독립 처리")
    void 동일_사용자_중복_생성_차단과_다른_사용자_독립_처리() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        when(storage.prepare(eq(1L), any(), any())).thenReturn(snapshot);
        when(storage.prepare(eq(2L), any(), any())).thenReturn(snapshot);
        when(generation.generate(input)).thenAnswer(invocation -> {
            started.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("테스트 대기 초과");
            }
            return generated;
        });
        try {
            var first = executor.submit(() -> service.create(1L, session, request));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            BusinessException exception = assertThrows(BusinessException.class, () ->
                    service.create(1L, session, request));
            assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MEALPLAN_GENERATION_IN_PROGRESS);
            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            service.create(2L, session, request);
            verify(storage).prepare(1L, session, request);
            verify(storage).prepare(2L, session, request);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    // 기존 구성과 변경 조건을 주간 계획 다시 제안과 저장에 전달하는지 확인
    @Test
    @DisplayName("주간 계획 다시 제안의 입력과 AI 및 저장 연결")
    void 주간_계획_다시_제안의_입력과_AI_및_저장_연결() {
        var previous = new MealPlanStorageService.RegenerationSnapshot(input, 3, generated, Set.of(1L));
        when(storage.prepareRegeneration(1L, session, 7L, request)).thenReturn(previous);
        when(generation.regenerate(input, generated)).thenReturn(generated);
        when(storage.saveRegeneration(1L, session, 7L, previous, generated)).thenReturn(response());

        assertThat(service.regenerate(1L, session, 7L, request)).isEqualTo(response());
        verify(storage).saveRegeneration(1L, session, 7L, previous, generated);
    }

    // 다시 제안에서도 기존 생성과 같은 공개 오류 변환 및 실패 후 재시도 허용 검증
    @ParameterizedTest
    @EnumSource(Reason.class)
    @DisplayName("다시 제안 AI 실패의 오류 변환과 진행 해제")
    void 다시_제안_AI_실패의_오류_변환과_진행_해제(Reason reason) {
        var previous = new MealPlanStorageService.RegenerationSnapshot(input, 3, generated, Set.of(1L));
        when(storage.prepareRegeneration(1L, session, 7L, request)).thenReturn(previous);
        when(generation.regenerate(input, generated)).thenThrow(new AiGenerationException(reason)).thenReturn(generated);

        ErrorCode expected = switch (reason) {
            case TIMEOUT -> ErrorCode.MEALPLAN_GENERATION_TIMEOUT;
            case SERVER_ERROR, NETWORK_ERROR, RATE_LIMITED, LOCAL_CAPACITY, INTERRUPTED ->
                    ErrorCode.MEALPLAN_GENERATION_UNAVAILABLE;
            case VALIDATION_FAILED, INVALID_RESPONSE, REFUSAL, INCOMPLETE -> ErrorCode.MEALPLAN_GENERATION_FAILED;
            default -> ErrorCode.INTERNAL_SERVER_ERROR;
        };
        var exception = assertThrows(BusinessException.class, () ->
                service.regenerate(1L, session, 7L, request));
        assertThat(exception.getErrorCode()).isEqualTo(expected);
        assertThat(exception.getDetails()).isNull();
        verify(storage, never()).saveRegeneration(any(), any(), any(), any(), any());
        service.regenerate(1L, session, 7L, request);
        verify(storage).saveRegeneration(1L, session, 7L, previous, generated);
    }

    // 생성 중 도착한 다시 제안도 같은 사용자 진행 관리로 차단
    @Test
    @DisplayName("최초 생성 중 다시 제안의 중복 실행 차단")
    void 최초_생성_중_다시_제안의_중복_실행_차단() {
        when(storage.prepare(1L, session, request)).thenReturn(snapshot);
        when(generation.generate(input)).thenAnswer(invocation -> {
            var exception = assertThrows(BusinessException.class, () ->
                    service.regenerate(1L, session, 7L, request));
            assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MEALPLAN_GENERATION_IN_PROGRESS);
            return generated;
        });
        service.create(1L, session, request);
        verify(storage, never()).prepareRegeneration(any(), any(), any(), any());
    }

    // 다시 제안 중 최초 생성과 추가 다시 제안이 같은 진행 정보를 사용하는지 확인
    @Test
    @DisplayName("다시 제안 중 최초 생성과 추가 다시 제안의 차단")
    void 다시_제안_중_최초_생성과_추가_다시_제안의_차단() {
        var previous = new MealPlanStorageService.RegenerationSnapshot(input, 3, generated, Set.of(1L));
        when(storage.prepareRegeneration(1L, session, 7L, request)).thenReturn(previous);
        when(generation.regenerate(input, generated)).thenAnswer(invocation -> {
            assertThat(assertThrows(BusinessException.class, () ->
                    service.create(1L, session, request)).getErrorCode())
                    .isEqualTo(ErrorCode.MEALPLAN_GENERATION_IN_PROGRESS);
            assertThat(assertThrows(BusinessException.class, () ->
                    service.regenerate(1L, session, 7L, request)).getErrorCode())
                    .isEqualTo(ErrorCode.MEALPLAN_GENERATION_IN_PROGRESS);
            return generated;
        });
        service.regenerate(1L, session, 7L, request);
        verify(storage, never()).prepare(any(), any(), any());
    }

    // 저장된 조건과 기존 계획 및 대상 요일을 AI 생성과 저장에 전달
    @Test
    @DisplayName("요일별 계획 다시 제안의 입력과 AI 및 저장 연결")
    void 요일별_계획_다시_제안의_입력과_AI_및_저장_연결() {
        var previous = new MealPlanStorageService.RegenerationSnapshot(input, 3, generated, Set.of(1L));
        var dayInput = new AiMealPlanDayRequest(input, generated, DayOfWeek.WEDNESDAY);
        when(storage.prepareDayRegeneration(1L, session, 7L, DayOfWeek.WEDNESDAY)).thenReturn(previous);
        when(generation.generateDay(dayInput)).thenReturn(generated);
        when(storage.saveDayRegeneration(1L, session, 7L, DayOfWeek.WEDNESDAY, previous, generated))
                .thenReturn(response());

        assertThat(service.regenerateDay(1L, session, 7L, DayOfWeek.WEDNESDAY)).isEqualTo(response());
        verify(storage).saveDayRegeneration(1L, session, 7L, DayOfWeek.WEDNESDAY, previous, generated);
    }

    // 요일별 생성도 같은 공개 오류 변환을 사용하고 실패 후 진행 해제
    @ParameterizedTest
    @EnumSource(Reason.class)
    @DisplayName("요일별 계획 AI 실패의 공개 오류 변환과 진행 해제")
    void 요일별_계획_AI_실패의_공개_오류_변환과_진행_해제(Reason reason) {
        var previous = new MealPlanStorageService.RegenerationSnapshot(input, 3, generated, Set.of(1L));
        when(storage.prepareDayRegeneration(1L, session, 7L, DayOfWeek.WEDNESDAY)).thenReturn(previous);
        when(generation.generateDay(any())).thenThrow(new AiGenerationException(reason)).thenReturn(generated);
        ErrorCode expected = switch (reason) {
            case TIMEOUT -> ErrorCode.MEALPLAN_GENERATION_TIMEOUT;
            case SERVER_ERROR, NETWORK_ERROR, RATE_LIMITED, LOCAL_CAPACITY, INTERRUPTED -> ErrorCode.MEALPLAN_GENERATION_UNAVAILABLE;
            case VALIDATION_FAILED, INVALID_RESPONSE, REFUSAL, INCOMPLETE -> ErrorCode.MEALPLAN_GENERATION_FAILED;
            default -> ErrorCode.INTERNAL_SERVER_ERROR;
        };

        var exception = assertThrows(BusinessException.class,
                () -> service.regenerateDay(1L, session, 7L, DayOfWeek.WEDNESDAY));
        assertThat(exception.getErrorCode()).isEqualTo(expected);
        verify(storage, never()).saveDayRegeneration(any(), any(), any(), any(), any(), any());
        service.regenerateDay(1L, session, 7L, DayOfWeek.WEDNESDAY);
        verify(storage).saveDayRegeneration(1L, session, 7L, DayOfWeek.WEDNESDAY, previous, generated);
    }

    // 요일별 생성 중 세 경로 모두 같은 사용자에 대한 추가 호출 차단
    @Test
    @DisplayName("요일별 생성 중 최초 생성과 두 다시 제안 경로의 차단")
    void 요일별_생성_중_최초_생성과_두_다시_제안_경로의_차단() {
        var previous = new MealPlanStorageService.RegenerationSnapshot(input, 3, generated, Set.of(1L));
        when(storage.prepareDayRegeneration(1L, session, 7L, DayOfWeek.WEDNESDAY)).thenReturn(previous);
        when(generation.generateDay(any())).thenAnswer(invocation -> {
            assertThat(assertThrows(BusinessException.class, () -> service.create(1L, session, request)).getErrorCode())
                    .isEqualTo(ErrorCode.MEALPLAN_GENERATION_IN_PROGRESS);
            assertThat(assertThrows(BusinessException.class, () -> service.regenerate(1L, session, 7L, request)).getErrorCode())
                    .isEqualTo(ErrorCode.MEALPLAN_GENERATION_IN_PROGRESS);
            assertThat(assertThrows(BusinessException.class, () -> service.regenerateDay(1L, session, 7L, DayOfWeek.MONDAY)).getErrorCode())
                    .isEqualTo(ErrorCode.MEALPLAN_GENERATION_IN_PROGRESS);
            return generated;
        });

        service.regenerateDay(1L, session, 7L, DayOfWeek.WEDNESDAY);
        verify(storage, never()).prepare(any(), any(), any());
        verify(storage, never()).prepareRegeneration(any(), any(), any(), any());
    }

    // 요일별 저장 실패가 다음 사용자 요청을 차단하지 않는지 확인
    @Test
    @DisplayName("요일별 저장 실패 후 생성 진행 해제")
    void 요일별_저장_실패_후_생성_진행_해제() {
        var previous = new MealPlanStorageService.RegenerationSnapshot(input, 3, generated, Set.of(1L));
        when(storage.prepareDayRegeneration(1L, session, 7L, DayOfWeek.WEDNESDAY)).thenReturn(previous);
        when(generation.generateDay(any())).thenReturn(generated);
        when(storage.saveDayRegeneration(1L, session, 7L, DayOfWeek.WEDNESDAY, previous, generated))
                .thenThrow(new IllegalStateException()).thenReturn(response());

        assertThrows(IllegalStateException.class, () -> service.regenerateDay(1L, session, 7L, DayOfWeek.WEDNESDAY));
        assertThat(service.regenerateDay(1L, session, 7L, DayOfWeek.WEDNESDAY)).isEqualTo(response());
    }

    // 흐름 연결 테스트에서 사용할 저장 응답
    private CurrentMealPlanResponse response() {
        return new CurrentMealPlanResponse(
                false,
                MealPlanStatus.DRAFT,
                input.weekStartDate(),
                input.weekStartDate(),
                null,
                14,
                2,
                Instant.parse("2026-11-16T15:00:00Z")
        );
    }
}
