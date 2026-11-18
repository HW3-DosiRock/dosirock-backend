package com.dosirock.mealplan.controller;

import com.dosirock.global.response.CommonResponse;
import com.dosirock.global.security.AuthenticatedUser;
import com.dosirock.mealplan.domain.MealPlanStatus;
import com.dosirock.mealplan.dto.CreateMealPlanRequest;
import com.dosirock.mealplan.dto.CurrentMealPlanResponse;
import com.dosirock.mealplan.dto.MealPlanResponse;
import com.dosirock.mealplan.dto.MealPlanResponse.DayPlan;
import com.dosirock.mealplan.dto.MealPlanResponse.Menu;
import com.dosirock.mealplan.dto.MealPlanResponse.MenuIngredient;
import com.dosirock.mealplan.dto.MealPlanResponse.Shortage;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

// [더미] 이번 주 도시락 계획 API
// shortcut: 사용자 공통 월~금 고정 응답, 실제 계획 저장과 AI 연동 구현 시 교체
@RestController
@RequestMapping(value = "/api/meal-plans", produces = MediaType.APPLICATION_JSON_VALUE)
public class MealPlanController {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    // 이번 주 계획 조회 (탭을 열 때마다): GET /api/meal-plans/current
    // 더미는 항상 READY. 화면 시험용으로 NONE이나 GENERATING으로 바꿔 볼 수 있다
    @GetMapping("/current")
    public CommonResponse<CurrentMealPlanResponse> getCurrentMealPlan(
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return CommonResponse.success(
                new CurrentMealPlanResponse(true, MealPlanStatus.READY, dummyPlan())
        );
    }

    // 이번 주 메뉴 제안 받기 (버튼 누를 때만): POST /api/meal-plans
    // 앱의 요청 대기 화면 확인을 위한 3초 지연, 실제 AI 처리 시간과 무관
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommonResponse<MealPlanResponse> createMealPlan(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestBody CreateMealPlanRequest request
    ) throws InterruptedException {
        Thread.sleep(3_000);
        return CommonResponse.success(dummyPlan());
    }

    // 고정된 월~금 계획
    private MealPlanResponse dummyPlan() {
        LocalDate monday = LocalDate.now(SEOUL).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));

        List<DayPlan> days = List.of(
                day(monday, DayOfWeek.MONDAY, menu("닭고기 간장조림", 25,
                        List.of(have(35L, "닭고기", "250", "g"), have(1L, "양파", "100", "g"), have(57L, "간장", "10", "ml")),
                        List.of("닭고기를 한입 크기로 썰어요.", "양파를 채 썰어요.",
                                "팬에 닭고기를 굽다가 양파를 넣어요.", "간장과 물을 넣고 졸여요."))),
                day(monday, DayOfWeek.TUESDAY, menu("팽이버섯 달걀말이", 15,
                        List.of(have(39L, "달걀", "2", "개"), have(25L, "팽이버섯", "100", "g"), need(5L, "대파", "20", "g")),
                        List.of("달걀을 풀어요.", "팽이버섯과 대파를 잘게 썰어 넣어요.",
                                "약불에서 얇게 부쳐요.", "돌돌 말아 한 김 식혀 썰어요."))),
                day(monday, DayOfWeek.WEDNESDAY, menu("두부조림", 20,
                        List.of(have(40L, "두부", "300", "g"), have(57L, "간장", "10", "ml"), need(5L, "대파", "20", "g")),
                        List.of("두부를 도톰하게 썰어요.", "앞뒤로 노릇하게 구워요.",
                                "간장 양념을 끼얹어요.", "대파를 올려 졸여요."))),
                day(monday, DayOfWeek.THURSDAY, menu("닭고기 양파볶음", 20,
                        List.of(have(35L, "닭고기", "250", "g"), have(1L, "양파", "100", "g")),
                        List.of("닭고기를 먹기 좋게 썰어요.", "양파를 굵게 썰어요.",
                                "닭고기를 먼저 볶아요.", "양파를 넣고 숨이 죽을 때까지 볶아요."))),
                day(monday, DayOfWeek.FRIDAY, menu("달걀 볶음밥", 15,
                        List.of(have(39L, "달걀", "2", "개"), have(1L, "양파", "50", "g"), need(5L, "대파", "20", "g")),
                        List.of("양파와 대파를 잘게 썰어요.", "대파로 파기름을 내요.",
                                "달걀을 스크램블해요.", "밥을 넣고 함께 볶아요.")))
        );

        List<Shortage> shortages = List.of(
                new Shortage(5L, "대파", new BigDecimal("60"), "g")
        );

        return new MealPlanResponse(monday, days, shortages);
    }

    // 아래는 더미 데이터를 짧게 쓰기 위한 도우미

    private static DayPlan day(LocalDate monday, DayOfWeek dayOfWeek, Menu... menus) {
        int total = 0;
        for (Menu menu : menus) {
            total += menu.cookMinutes();
        }
        return new DayPlan(dayOfWeek, monday.with(dayOfWeek), total, List.of(menus));
    }

    private static Menu menu(String name, int cookMinutes, List<MenuIngredient> ingredients, List<String> steps) {
        return new Menu(name, cookMinutes, ingredients, steps);
    }

    // 냉장고에 있는 재료
    private static MenuIngredient have(Long id, String name, String amount, String unit) {
        return new MenuIngredient(id, name, new BigDecimal(amount), unit, true);
    }

    // 냉장고에 없는 재료
    private static MenuIngredient need(Long id, String name, String amount, String unit) {
        return new MenuIngredient(id, name, new BigDecimal(amount), unit, false);
    }
}
