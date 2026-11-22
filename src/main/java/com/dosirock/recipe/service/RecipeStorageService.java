package com.dosirock.recipe.service;

import com.dosirock.cooking.repository.CookingRecordRepository;
import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.mealplan.domain.MealPlanIngredient;
import com.dosirock.mealplan.domain.MealPlanMenu;
import com.dosirock.mealplan.repository.MealPlanDayRepository;
import com.dosirock.mealplan.repository.MealPlanMenuRepository;
import com.dosirock.price.domain.IngredientAmount;
import com.dosirock.price.service.PriceService;
import com.dosirock.recipe.domain.Recipe;
import com.dosirock.recipe.domain.RecipeIngredientCalculator;
import com.dosirock.recipe.domain.RecipeIngredientCalculator.Requirement;
import com.dosirock.recipe.dto.AiRecipeRequest;
import com.dosirock.recipe.dto.AiRecipeResponse;
import com.dosirock.recipe.dto.RecipeResponse;
import com.dosirock.recipe.repository.RecipeRepository;
import com.dosirock.recipe.repository.RecipeStepRepository;
import com.dosirock.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

// 상세 레시피의 입력 확보와 저장, 현재 재고 및 가격 조회의 트랜잭션 처리
@Service
@RequiredArgsConstructor
public class RecipeStorageService {

    // 재고가 이중으로 차감되지 않도록 이미 조리 완료한 요일 조회
    private final CookingRecordRepository cookingRecordRepository;

    // 레시피 조회와 저장의 사용자 행 락과 현재 로그인 세션 재확인
    private final UserService userService;
    // 사용자 소유 메뉴와 계획 내 메뉴별 재료 사용량 조회
    private final MealPlanMenuRepository menuRepository;
    // 주간 재고 배분에 포함할 상비 반찬과 요일 순서 조회
    private final MealPlanDayRepository dayRepository;
    // 메뉴별 레시피와 조리 단계 조회 및 저장
    private final RecipeRepository recipeRepository;
    // 조리 단계별 사용 재료 ID의 별도 일괄 조회
    private final RecipeStepRepository stepRepository;
    // 현재 수량 재고와 기본 재료 보유 상태 조회
    private final InventoryItemRepository inventoryRepository;
    // 메뉴 전체 사용량 기준 예상 재료비 계산
    private final PriceService priceService;
    // 조리 문장과 같은 기준으로 재료 목록의 계량 안내 계산
    private final RecipeMeasurementService measurementService;

    // 현재 세션과 소유 메뉴 확인 후 저장본을 현재 재고와 가격으로 반환
    @Transactional
    public Optional<RecipeResponse> findSaved(Long userId, UUID sessionId, Long menuId) {
        userService.lockCurrentSessionUser(userId, sessionId);
        MealPlanMenu menu = ownedMenu(userId, menuId);
        return recipeRepository.findWithStepsByMenuId(menuId).map(recipe -> response(userId, menu, recipe));
    }

    // 생성 직전 저장본 재확인과 AI 입력 확보, 반환 후 DB 트랜잭션 종료
    @Transactional
    public Preparation prepare(Long userId, UUID sessionId, Long menuId) {
        userService.lockCurrentSessionUser(userId, sessionId);
        MealPlanMenu menu = ownedMenu(userId, menuId);
        var saved = recipeRepository.findWithStepsByMenuId(menuId);
        if (saved.isPresent()) {
            return new Preparation(null, response(userId, menu, saved.get()));
        }

        // 재고나 가격을 제외하고 해당 메뉴에 저장된 재료와 기준 수량만 복사
        var ingredients = amounts(menu).stream()
                .map(amount -> new AiRecipeRequest.IngredientInput(
                        amount.getIngredient().getId(),
                        amount.getIngredient().getName(),
                        amount.getQuantity(),
                        amount.getIngredient().getUnit().getSymbol()
                ))
                .toList();
        return new Preparation(new AiRecipeRequest(menu.getName(), ingredients), null);
    }

    // AI 처리 중 변경된 세션과 메뉴를 확인하고 레시피 전체를 한 트랜잭션으로 저장
    @Transactional
    public RecipeService.RecipeResult save(
            Long userId,
            UUID sessionId,
            Long menuId,
            AiRecipeResponse result
    ) {
        // 계획 교체와 세션 종료도 같은 사용자 락을 사용하므로 저장 전에 순서대로 확인
        userService.lockCurrentSessionUser(userId, sessionId);
        MealPlanMenu menu = ownedMenu(userId, menuId);
        var saved = recipeRepository.findWithStepsByMenuId(menuId);
        if (saved.isPresent()) {
            // 다른 앱 서버가 먼저 저장한 경우 기존 조리 단계를 덮어쓰지 않고 재사용
            return new RecipeService.RecipeResult(response(userId, menu, saved.get()), false);
        }
        if (result.status() != AiRecipeResponse.Status.OK) {
            throw new BusinessException(ErrorCode.RECIPE_GENERATION_FAILED);
        }

        // 생성 Service의 검증을 통과한 단계와 사용 ID만 저장, 재료와 수량은 메뉴에 유지
        Recipe recipe = new Recipe(menu);
        for (var step : result.steps()) {
            recipe.addStep(step.instruction(), new LinkedHashSet<>(step.ingredientIds()));
        }
        recipeRepository.saveAndFlush(recipe);
        return new RecipeService.RecipeResult(response(userId, menu, recipe), true);
    }

    // 다른 계정과 이미 삭제된 메뉴는 같은 오류로 처리
    private MealPlanMenu ownedMenu(Long userId, Long menuId) {
        return menuRepository.findWithIngredientsByIdAndUserId(menuId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MEALPLAN_MENU_NOT_FOUND));
    }

    // 재료 목록은 기존 분류 코드와 분류 안 표시 순서로 정렬
    private List<MealPlanIngredient> amounts(MealPlanMenu menu) {
        return menu.getIngredients().stream()
                .sorted(Comparator.comparing((MealPlanIngredient amount) -> amount.getIngredient().getCategory().name())
                        .thenComparingInt(amount -> amount.getIngredient().getDisplayOrder()))
                .toList();
    }

    // 저장된 조리 단계와 현재 재고 및 메뉴 전체 재료비로 상세 응답 구성
    private RecipeResponse response(Long userId, MealPlanMenu menu, Recipe recipe) {
        Set<Long> completedDays = new HashSet<>(cookingRecordRepository.findCompletedDayIdsByUserIdAndMealPlanId(
                userId,
                menu.getDay().getMealPlan().getId()
        ));
        // 요일별 상비 반찬과 메뉴 사용량을 나눠 일괄 조회
        var menusByDay = menuRepository.findAllWithIngredientsByMealPlanId(menu.getDay().getMealPlan().getId())
                .stream()
                .collect(Collectors.groupingBy(item -> item.getDay().getId()));
        List<Requirement> preceding = new ArrayList<>();
        boolean reached = false;
        for (var day : dayRepository.findAllWithReadySidesByMealPlanId(menu.getDay().getMealPlan().getId())) {
            // 완료 요일의 메뉴와 상비 반찬은 중복 배분하지 않되 선택 메뉴의 조회는 유지
            if (completedDays.contains(day.getId())) {
                if (day.getId().equals(menu.getDay().getId())) {
                    reached = true;
                    break;
                }
                continue;
            }
            // 월~금과 메뉴 표시 순번으로 선택 메뉴 이전의 사용량만 배분
            for (var item : menusByDay.getOrDefault(day.getId(), List.of())) {
                if (item.getId().equals(menu.getId())) {
                    reached = true;
                    break;
                }
                preceding.addAll(requirements(item.getIngredients()));
            }
            if (reached) {
                break;
            }
            preceding.addAll(requirements(day.getReadySides()));
        }
        if (!reached) {
            throw new BusinessException(ErrorCode.MEALPLAN_MENU_NOT_FOUND);
        }

        // 수량 재고와 기본 재료 보유 여부를 분리하고 실제 냉장고는 변경하지 않음
        var inventory = new HashMap<Long, BigDecimal>();
        Set<Long> present = new HashSet<>();
        for (var item : inventoryRepository.findAllByUserIdOrderByIngredientCategoryAscIngredientDisplayOrderAsc(userId)) {
            if (item.getIngredient().getManagementType() == IngredientManagementType.PRESENCE) {
                present.add(item.getIngredient().getId());
            } else {
                inventory.put(item.getIngredient().getId(), item.getQuantity());
            }
        }
        var amounts = amounts(menu);
        var available = RecipeIngredientCalculator.calculate(preceding, requirements(amounts), inventory, present);
        var ingredients = new ArrayList<RecipeResponse.Ingredient>();
        for (int index = 0; index < amounts.size(); index++) {
            var amount = amounts.get(index);
            var ingredient = amount.getIngredient();
            var allocation = available.get(index);
            ingredients.add(new RecipeResponse.Ingredient(
                    ingredient.getId(),
                    ingredient.getName(),
                    ingredient.getManagementType(),
                    amount.getQuantity(),
                    ingredient.getUnit().getSymbol(),
                    allocation.availableQuantity(),
                    allocation.shortageQuantity(),
                    measurementService.measurementHint(
                            ingredient.getName(),
                            amount.getQuantity(),
                            ingredient.getUnit().getSymbol()
                    )
            ));
        }

        // 재고 부족 여부와 관계없이 메뉴 전체 사용량으로 한 번만 가격 계산
        var cost = priceService.estimateRecipeCost(amounts.stream()
                .map(amount -> new IngredientAmount(
                        amount.getIngredient().getId(),
                        amount.getQuantity(),
                        amount.getIngredient().getUnit()
                ))
                .toList());
        var steps = stepRepository.findAllWithIngredientsByRecipeId(recipe.getId()).stream()
                .map(step -> new RecipeResponse.Step(
                        step.getStepNumber(),
                        step.getInstruction(),
                        step.getIngredientIds().stream().sorted().toList()
                ))
                .toList();
        return new RecipeResponse(
                menu.getId(),
                menu.getName(),
                List.copyOf(ingredients),
                steps,
                cost.totalCost(),
                cost.status(),
                cost.missingPriceIngredientIds()
        );
    }

    // 계획에 저장된 재료 사용량을 재고 배분 계산의 입력으로 변환
    private List<Requirement> requirements(List<MealPlanIngredient> amounts) {
        return amounts.stream()
                .map(amount -> new Requirement(
                        amount.getIngredient().getId(),
                        amount.getIngredient().getManagementType(),
                        amount.getQuantity()
                ))
                .toList();
    }

    // 저장본이 있으면 응답을, 없으면 외부 호출에 사용할 입력을 전달
    public record Preparation(AiRecipeRequest input, RecipeResponse savedResponse) {
    }
}
