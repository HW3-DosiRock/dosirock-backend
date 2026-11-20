package com.dosirock.mealplan.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;

// 한국 날짜 기준 주간 계획의 대상 주와 요일 기본 선택 날짜 계산
@Service
@RequiredArgsConstructor
public class MealPlanWeekService {

    // 대상 주와 요일 판정의 기준 시간대
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    // 한국 날짜 판정에 사용할 현재 시각 제공
    private final Clock clock;

    // 현재 시각 기준 대상 주 시작일과 요일 기본 선택 날짜 계산
    public WeekDates resolve() {
        // 자정 전환 중 두 날짜의 불일치 방지를 위한 현재 시각 1회 조회
        LocalDate today = clock.instant().atZone(KOREA).toLocalDate();
        return resolve(today);
    }

    // 전달받은 한국 날짜로 대상 주와 기본 선택 날짜 계산
    public WeekDates resolve(LocalDate today) {
        if (today == null) {
            throw new IllegalArgumentException("대상 주 판정 날짜는 필수입니다.");
        }
        DayOfWeek dayOfWeek = today.getDayOfWeek();

        // 토요일부터 다음 주로 전환하고 주말의 기본 선택을 월요일로 통일
        if (dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY) {
            LocalDate nextMonday = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
            return new WeekDates(nextMonday, nextMonday);
        }

        // 평일의 이번 주 월요일과 오늘 기본 선택
        return new WeekDates(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), today);
    }

    // 대상 주 시작일인 월요일과 화면에서 처음 선택할 날짜
    public record WeekDates(LocalDate weekStartDate, LocalDate defaultSelectedDate) {
    }
}
