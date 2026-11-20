package com.dosirock.mealplan.service;

import com.dosirock.mealplan.service.MealPlanWeekService.WeekDates;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// Spring과 DB 없이 고정 UTC 시계로 한국 날짜와 대상 주 전환 검증
class MealPlanWeekServiceTest {

    // 평일의 이번 주 월요일과 오늘 선택, 금요일 마지막 순간과 연도 경계 검증
    @ParameterizedTest
    @CsvSource(textBlock = """
            2026-11-18T02:00:00Z, 2026-11-16, 2026-11-18
            2026-11-20T14:59:59Z, 2026-11-16, 2026-11-20
            2026-11-22T15:00:00Z, 2026-11-23, 2026-11-23
            2027-01-01T03:00:00Z, 2026-12-28, 2027-01-01
            """)
    @DisplayName("평일의 이번 주 대상과 오늘 기본 선택")
    void 평일의_이번_주_대상과_오늘_기본_선택(
            Instant now,
            LocalDate weekStartDate,
            LocalDate defaultSelectedDate
    ) {
        WeekDates dates = 판정기(now).resolve();

        assertThat(dates.weekStartDate()).isEqualTo(weekStartDate);
        assertThat(dates.defaultSelectedDate()).isEqualTo(defaultSelectedDate);
    }

    // 토요일 자정과 일요일, 월말과 연말 주말의 다음 주 월요일 선택 검증
    @ParameterizedTest
    @CsvSource(textBlock = """
            2026-11-20T15:00:00Z, 2026-11-23
            2026-11-22T06:00:00Z, 2026-11-23
            2026-10-30T15:00:00Z, 2026-11-02
            2027-01-01T15:00:00Z, 2027-01-04
            """)
    @DisplayName("주말의 다음 주 대상과 월요일 기본 선택")
    void 주말의_다음_주_대상과_월요일_기본_선택(
            Instant now,
            LocalDate weekStartDate
    ) {
        WeekDates dates = 판정기(now).resolve();

        assertThat(dates.weekStartDate()).isEqualTo(weekStartDate);
        assertThat(dates.defaultSelectedDate()).isEqualTo(weekStartDate);
    }

    // 전달한 날짜 기준의 주 판정과 날짜 누락 거부 검증
    @Test
    @DisplayName("전달한 날짜의 주 판정과 날짜 누락 거부")
    void 전달한_날짜의_주_판정과_날짜_누락_거부() {
        MealPlanWeekService service = 판정기(Instant.parse("2026-11-18T02:00:00Z"));

        assertThat(service.resolve(LocalDate.of(2026, 11, 21)))
                .isEqualTo(new WeekDates(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 23)));
        assertThrows(IllegalArgumentException.class, () -> service.resolve(null));
    }

    // 검증 기준 시각을 고정한 주간 계획 계산 Service 생성
    private MealPlanWeekService 판정기(Instant now) {
        return new MealPlanWeekService(Clock.fixed(now, ZoneOffset.UTC));
    }
}
