package com.dosirock.cooking.service;

import com.dosirock.cooking.repository.CookingRecordRepository;
import com.dosirock.cooking.repository.CookingRecordRepository.MonthlySummary;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 고정 시각과 집계 결과로 한국 기준 월 범위 및 요약 응답 구성 검증
class CookingSummaryServiceTest {

    // 한국 기준 월 시작 이상, 다음 달 시작 미만의 조회 범위 확인
    @ParameterizedTest
    @CsvSource(textBlock = """
            2026-10-31T14:59:59Z, 2026-10, 2026-09-30T15:00:00Z, 2026-10-31T15:00:00Z
            2026-10-31T15:00:00Z, 2026-11, 2026-10-31T15:00:00Z, 2026-11-30T15:00:00Z
            2026-11-30T14:59:59.999999Z, 2026-11, 2026-10-31T15:00:00Z, 2026-11-30T15:00:00Z
            2026-11-30T15:00:00Z, 2026-12, 2026-11-30T15:00:00Z, 2026-12-31T15:00:00Z
            2026-12-31T15:00:00Z, 2027-01, 2026-12-31T15:00:00Z, 2027-01-31T15:00:00Z
            2028-02-28T15:00:00Z, 2028-02, 2028-01-31T15:00:00Z, 2028-02-29T15:00:00Z
            """)
    @DisplayName("한국 기준 월별 조회 범위")
    void 한국_기준_월별_조회_범위(
            Instant now,
            String month,
            Instant from,
            Instant until
    ) {
        var repository = mock(CookingRecordRepository.class);
        var summary = mock(MonthlySummary.class);
        when(summary.getEstimatedSavings()).thenReturn(BigDecimal.ZERO);
        when(repository.summarizeByUserIdAndCompletedAtRange(1L, from, until)).thenReturn(summary);
        var service = new CookingSummaryService(repository, Clock.fixed(now, ZoneOffset.UTC));

        var result = service.getCurrentMonth(1L);

        assertThat(result.month()).isEqualTo(month);
        assertThat(result.completedCount()).isZero();
        assertThat(result.estimatedSavings()).isZero();
        assertThat(result.partialEstimationCount()).isZero();
        assertThat(result.unavailableEstimationCount()).isZero();
        verify(repository).summarizeByUserIdAndCompletedAtRange(1L, from, until);
    }

    // 음수 합계를 보정하지 않고 전체 횟수와 산정 상태별 기록 수를 그대로 전달
    @Test
    @DisplayName("음수 절약액과 부분 산정 및 미산정 기록 수 유지")
    void 음수_절약액과_부분_산정_및_미산정_기록_수_유지() {
        var repository = mock(CookingRecordRepository.class);
        var summary = mock(MonthlySummary.class);
        when(summary.getCompletedCount()).thenReturn(5L);
        when(summary.getEstimatedSavings()).thenReturn(new BigDecimal("-1000"));
        when(summary.getPartialEstimationCount()).thenReturn(1L);
        when(summary.getUnavailableEstimationCount()).thenReturn(2L);
        when(repository.summarizeByUserIdAndCompletedAtRange(eq(7L), any(), any())).thenReturn(summary);
        var clock = mock(Clock.class);
        when(clock.instant()).thenReturn(
                Instant.parse("2026-11-30T14:59:59Z"),
                Instant.parse("2026-11-30T15:00:00Z")
        );
        var service = new CookingSummaryService(repository, clock);

        var result = service.getCurrentMonth(7L);

        assertThat(result.month()).isEqualTo("2026-11");
        assertThat(result.completedCount()).isEqualTo(5);
        assertThat(result.estimatedSavings()).isEqualByComparingTo("-1000");
        assertThat(result.partialEstimationCount()).isEqualTo(1);
        assertThat(result.unavailableEstimationCount()).isEqualTo(2);
        verify(clock, times(1)).instant();
        verify(repository).summarizeByUserIdAndCompletedAtRange(
                7L,
                Instant.parse("2026-10-31T15:00:00Z"),
                Instant.parse("2026-11-30T15:00:00Z")
        );
    }
}
