package com.dosirock.mealplan.service;

import com.dosirock.cooking.repository.CookingRecordRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.repository.CoupangLinkRepository;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.mealplan.domain.MealPlanIngredient;
import com.dosirock.mealplan.domain.MealPlanMenu;
import com.dosirock.mealplan.domain.MealPlanShortageCalculator;
import com.dosirock.mealplan.domain.MealPlanShortageCalculator.Requirement;
import com.dosirock.mealplan.domain.MealPlanShortageCalculator.Shortage;
import com.dosirock.mealplan.dto.MealPlanShortageResponse;
import com.dosirock.mealplan.dto.MealPlanShortageResponse.Item;
import com.dosirock.mealplan.dto.MealPlanShortageResponse.PriceInfo;
import com.dosirock.mealplan.repository.MealPlanDayRepository;
import com.dosirock.mealplan.repository.MealPlanMenuRepository;
import com.dosirock.mealplan.repository.MealPlanRepository;
import com.dosirock.price.domain.CostEstimationStatus;
import com.dosirock.price.domain.IngredientPrice;
import com.dosirock.price.domain.PriceCalculator;
import com.dosirock.price.domain.PriceStatus;
import com.dosirock.price.service.PriceService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

// 저장된 주간 계획과 현재 재고의 부족량, 예상 비용 및 구매 링크 조회
@Service
@RequiredArgsConstructor
public class MealPlanShortageService {

    // 부족량 계산에서 제외할 조리 완료 요일 조회
    private final CookingRecordRepository cookingRecordRepository;

    // 다른 계정의 계획 조회를 막기 위한 계획 소유 확인
    private final MealPlanRepository mealPlanRepository;
    // 요일별 상비 반찬과 재료 기준 정보 조회
    private final MealPlanDayRepository mealPlanDayRepository;
    // 국과 조리 요리의 재료 사용량 일괄 조회
    private final MealPlanMenuRepository mealPlanMenuRepository;
    // 현재 수량과 기본 재료 보유 상태 조회
    private final InventoryItemRepository inventoryItemRepository;
    // 조사일과 가격 상태가 반영된 부족 재료 가격 조회
    private final PriceService priceService;
    // 가격 조사 근거와 구분된 재료별 구매 링크 조회
    private final CoupangLinkRepository coupangLinkRepository;

    // 소유 계획의 부족 재료와 비용 조회, 재고와 계획 및 이용 횟수 미변경
    @Transactional(readOnly = true)
    public MealPlanShortageResponse getShortages(Long userId, Long mealPlanId) {
        // 구성과 재고를 읽기 전에 소유 확인, 계획 확정 여부와 관계없이 조회 허용
        mealPlanRepository.findByIdAndUserId(mealPlanId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MEALPLAN_NOT_FOUND));

        Set<Long> completedDays = new HashSet<>(cookingRecordRepository.findCompletedDayIdsByUserIdAndMealPlanId(
                userId,
                mealPlanId
        ));
        // 요일마다 조회를 반복하지 않도록 메뉴 사용량과 상비 반찬을 각각 일괄 조회
        Map<Long, List<MealPlanMenu>> menusByDay = mealPlanMenuRepository.findAllWithIngredientsByMealPlanId(mealPlanId)
                .stream()
                .collect(Collectors.groupingBy(menu -> menu.getDay().getId()));
        Map<Long, Ingredient> ingredients = new HashMap<>();
        List<Requirement> requirements = new ArrayList<>();
        for (var day : mealPlanDayRepository.findAllWithReadySidesByMealPlanId(mealPlanId)) {
            // 완료한 요일은 실제 재고에서 이미 차감했으므로 필요량에서 제외
            if (completedDays.contains(day.getId())) {
                continue;
            }
            // 메뉴 이름이 월~금 순서를 유지하도록 같은 요일의 국과 요리, 상비 반찬 순으로 입력 구성
            for (var menu : menusByDay.getOrDefault(day.getId(), List.of())) {
                for (var amount : menu.getIngredients()) {
                    addRequirement(requirements, ingredients, amount, menu.getName());
                }
            }
            for (var amount : day.getReadySides()) {
                addRequirement(requirements, ingredients, amount, amount.getIngredient().getName());
            }
        }

        // 수량 재고와 기본 재료 보유 상태를 분리해 같은 보유량의 중복 차감 방지
        Map<Long, BigDecimal> ownedQuantities = new HashMap<>();
        Set<Long> presentIngredientIds = new HashSet<>();
        var inventory = inventoryItemRepository
                .findAllByUserIdOrderByIngredientCategoryAscIngredientDisplayOrderAsc(userId);
        for (var item : inventory) {
            Long ingredientId = item.getIngredient().getId();
            if (item.getIngredient().getManagementType() == IngredientManagementType.PRESENCE) {
                presentIngredientIds.add(ingredientId);
            } else {
                ownedQuantities.put(ingredientId, item.getQuantity());
            }
        }
        var shortages = MealPlanShortageCalculator.calculate(requirements, ownedQuantities, presentIngredientIds);
        if (shortages.isEmpty()) {
            // 실제 부족분이 없으면 가격 부재로 판정하지 않고 정상 0원 반환
            return new MealPlanShortageResponse(
                    List.of(),
                    BigDecimal.ZERO,
                    CostEstimationStatus.COMPLETE,
                    List.of()
            );
        }

        // 표시 정보와 계산에 동일한 가격을 사용하고 가격 및 구매 링크를 각각 일괄 조회
        var ingredientIds = shortages.stream().map(Shortage::ingredientId).toList();
        Map<Long, IngredientPrice> prices = priceService.findPrices(ingredientIds);
        Map<Long, String> purchaseUrls = coupangLinkRepository.findAllByIngredientIdIn(ingredientIds).stream()
                .collect(Collectors.toMap(link -> link.getIngredient().getId(), link -> link.getUrl()));
        Map<Long, BigDecimal> costs = new HashMap<>();
        List<Long> missingPriceIds = new ArrayList<>();
        List<Item> items = new ArrayList<>();
        for (var shortage : shortages) {
            Ingredient ingredient = ingredients.get(shortage.ingredientId());
            IngredientPrice price = prices.get(ingredient.getId());
            if (price.status() == PriceStatus.UNAVAILABLE) {
                missingPriceIds.add(ingredient.getId());
            } else {
                // 표시용 반올림 가격 대신 원본 가격으로 계산, 합계에서만 원 단위 반올림
                costs.put(ingredient.getId(), PriceCalculator.calculateCost(
                        price.price(),
                        price.baseQuantity(),
                        shortage.shortageQuantity()
                ));
            }
            items.add(new Item(
                    ingredient.getId(),
                    ingredient.getName(),
                    shortage.shortageQuantity(),
                    ingredient.getUnit().getSymbol(),
                    ingredient.getManagementType(),
                    shortage.menuNames(),
                    priceInfo(price),
                    purchaseUrls.get(ingredient.getId())
            ));
        }
        var estimate = PriceCalculator.estimate(costs, missingPriceIds);
        return new MealPlanShortageResponse(
                List.copyOf(items),
                estimate.totalCost(),
                estimate.status(),
                estimate.missingPriceIngredientIds()
        );
    }

    // 저장된 재료 정보로 계산 입력 구성, 응답용 이름과 단위도 같은 재료에서 확보
    private void addRequirement(
            List<Requirement> requirements,
            Map<Long, Ingredient> ingredients,
            MealPlanIngredient amount,
            String menuName
    ) {
        Ingredient ingredient = amount.getIngredient();
        ingredients.put(ingredient.getId(), ingredient);
        requirements.add(new Requirement(
                ingredient.getId(),
                ingredient.getCategory(),
                ingredient.getDisplayOrder(),
                ingredient.getManagementType(),
                amount.getQuantity(),
                menuName
        ));
    }

    // 가격 부재 시에도 확인된 출처와 조사일을 유지한 표시 정보 구성
    private PriceInfo priceInfo(IngredientPrice price) {
        return new PriceInfo(
                price.displayPrice(),
                price.baseQuantity(),
                price.baseUnit() == null ? null : price.baseUnit().getSymbol(),
                price.source(),
                price.surveyDate(),
                price.status()
        );
    }
}
