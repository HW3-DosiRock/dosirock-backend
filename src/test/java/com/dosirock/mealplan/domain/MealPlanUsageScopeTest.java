package com.dosirock.mealplan.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.DayOfWeek;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

// 요일과 다시 제안 집계 구분의 대응 및 잘못된 요일 거부 검증
class MealPlanUsageScopeTest {

    // 각 평일의 독립된 이용 횟수 구분 반환 확인
    @ParameterizedTest
    @CsvSource({
            "MONDAY, DAY_RESUGGESTION_MONDAY", "TUESDAY, DAY_RESUGGESTION_TUESDAY",
            "WEDNESDAY, DAY_RESUGGESTION_WEDNESDAY", "THURSDAY, DAY_RESUGGESTION_THURSDAY",
            "FRIDAY, DAY_RESUGGESTION_FRIDAY"
    })
    @DisplayName("평일의 다시 제안 집계 구분 변환")
    void 평일의_다시_제안_집계_구분_변환(DayOfWeek day, MealPlanUsageScope scope) {
        assertThat(MealPlanUsageScope.fromDayOfWeek(day)).isEqualTo(scope);
    }

    // 계획 대상이 아닌 주말 집계 요청 거부
    @ParameterizedTest
    @EnumSource(value = DayOfWeek.class, names = {"SATURDAY", "SUNDAY"})
    @DisplayName("주말의 집계 구분 변환 거부")
    void 주말의_집계_구분_변환_거부(DayOfWeek day) {
        assertThrows(IllegalArgumentException.class, () -> MealPlanUsageScope.fromDayOfWeek(day));
    }

    // 요일 없이 집계 구분을 만들지 않는지 확인
    @Test
    @DisplayName("요일 누락의 집계 구분 변환 거부")
    void 요일_누락의_집계_구분_변환_거부() {
        assertThrows(IllegalArgumentException.class, () -> MealPlanUsageScope.fromDayOfWeek(null));
    }
}
