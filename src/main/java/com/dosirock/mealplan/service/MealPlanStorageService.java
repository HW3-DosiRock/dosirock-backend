package com.dosirock.mealplan.service;

import com.dosirock.global.exception.BusinessException;
import com.dosirock.global.exception.ErrorCode;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.inventory.repository.InventoryItemRepository;
import com.dosirock.mealplan.domain.MealPlan;
import com.dosirock.mealplan.domain.MealPlanDay;
import com.dosirock.mealplan.domain.MealPlanIngredient;
import com.dosirock.mealplan.domain.MealPlanMenu;
import com.dosirock.mealplan.domain.MealPlanStatus;
import com.dosirock.mealplan.dto.AiMealPlanRequest;
import com.dosirock.mealplan.dto.AiMealPlanResponse;
import com.dosirock.mealplan.dto.CreateMealPlanRequest;
import com.dosirock.mealplan.dto.CurrentMealPlanResponse;
import com.dosirock.mealplan.dto.MealPlanResponse;
import com.dosirock.mealplan.repository.MealPlanDayRepository;
import com.dosirock.mealplan.repository.MealPlanMenuRepository;
import com.dosirock.mealplan.repository.MealPlanRepository;
import com.dosirock.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

// 주간 계획의 입력 확보와 저장, 조회 및 확정 트랜잭션 처리
@Service
@RequiredArgsConstructor
public class MealPlanStorageService {

    // 대상 주와 이용 날짜 판정의 기준 시간대
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    // 동일 사용자 변경의 직렬화와 현재 세션 재확인
    private final UserService userService;
    // 사용자와 대상 주의 계획 조회와 신규 계획 저장
    private final MealPlanRepository mealPlanRepository;
    // 요일 구성과 상비 반찬 일괄 조회
    private final MealPlanDayRepository mealPlanDayRepository;
    // 메뉴와 재료별 필요량 일괄 조회
    private final MealPlanMenuRepository mealPlanMenuRepository;
    // AI 허용 재료와 응답 구성에 필요한 재료 기준 조회
    private final IngredientRepository ingredientRepository;
    // 보유 여부 판정과 AI 입력용 재고 조회
    private final InventoryItemRepository inventoryItemRepository;
    // 기준 날짜의 대상 주와 기본 선택 날짜 계산
    private final MealPlanWeekService weekService;
    // 일일 이용 한도 확인과 성공 횟수 집계
    private final MealPlanUsageService usageService;
    // 같은 처리 안의 날짜 판정을 위한 현재 시각 제공
    private final Clock clock;

    // 현재 대상 주의 계획 조회, 계획이 없어도 날짜와 일일 이용 정보 반환
    @Transactional(readOnly = true)
    public CurrentMealPlanResponse getCurrent(Long userId) {
        LocalDate today = today();
        LocalDate week = weekService.resolve(today).weekStartDate();
        MealPlan plan = mealPlanRepository.findByUserIdAndWeekStartDate(userId, week).orElse(null);
        return response(userId, today, plan);
    }

    // 사용자 락 안에서 생성 조건과 재고를 확보하고 엔티티 없는 AI 입력으로 반환
    @Transactional
    public GenerationSnapshot prepare(
            Long userId,
            UUID sessionId,
            CreateMealPlanRequest request
    ) {
        // 필터 인증 후 대기 중 종료된 세션을 거부하기 위한 사용자 락과 세션 재확인
        var user = userService.lockCurrentSessionUser(userId, sessionId);
        // 자정 전환에도 대상 주와 이용 날짜가 일치하도록 기준 날짜 1회 확보
        LocalDate today = today();
        LocalDate week = weekService.resolve(today).weekStartDate();

        // 불필요한 AI 호출을 막기 위한 기존 계획과 일일 한도 및 보유 재료 확인
        ensureAbsent(userId, week);
        usageService.ensureTotalAvailable(userId, today);
        if (!inventoryItemRepository.existsAvailableByUserId(userId)) {
            throw new BusinessException(ErrorCode.MEALPLAN_INVENTORY_EMPTY);
        }

        // AI 호출 전에 추천 조건의 미등록 재료와 중복 선택 거부
        Map<Long, Ingredient> ingredients = ingredients();
        selected(request.priorityIngredientIds(), ingredients, "priorityIngredientIds");
        selected(request.preferredIngredientIds(), ingredients, "preferredIngredientIds");

        // 수량 재료의 quantity와 기본 재료의 present를 구분한 보유 상태 전달
        var owned = inventoryItemRepository.findAllByUserIdOrderByIngredientCategoryAscIngredientDisplayOrderAsc(userId)
                .stream()
                .map(item -> new AiMealPlanRequest.OwnedIngredient(
                        item.getIngredient().getId(),
                        item.getQuantity(),
                        item.getIngredient().getManagementType() == IngredientManagementType.PRESENCE ? true : null
                ))
                .toList();

        // 보유하지 않은 추가 재료도 선택할 수 있도록 전체 허용 재료의 기준 정보 전달
        var allowed = ingredients.values().stream()
                .sorted(Comparator.comparing(Ingredient::getId))
                .map(item -> new AiMealPlanRequest.AllowedIngredient(
                        item.getId(),
                        item.getName(),
                        item.getUnit().getSymbol(),
                        (int) item.getDecimalPlaces(),
                        item.getManagementType()
                ))
                .toList();

        // AI 호출 중 입력이 바뀌지 않도록 조건 목록 복사와 입력 확보 시점 재고 버전 보관
        AiMealPlanRequest input = new AiMealPlanRequest(
                week,
                1,
                allowed,
                owned,
                List.copyOf(request.priorityIngredientIds()),
                List.copyOf(request.preferredIngredientIds()),
                request.includeSoup()
        );
        return new GenerationSnapshot(input, user.getInventoryVersion());
    }

    // 저장 직전의 상태를 재확인하고 계획과 성공 횟수를 같은 트랜잭션으로 저장
    @Transactional
    public CurrentMealPlanResponse save(
            Long userId,
            UUID sessionId,
            GenerationSnapshot snapshot,
            AiMealPlanResponse result
    ) {
        // AI 호출 중 종료되거나 만료된 세션의 저장을 막기 위한 사용자 락과 세션 재확인
        var user = userService.lockCurrentSessionUser(userId, sessionId);
        LocalDate today = today();
        var input = snapshot.input();

        // 토요일 자정 전환으로 대상 주가 달라진 생성 결과의 저장 거부
        if (!weekService.resolve(today).weekStartDate().equals(input.weekStartDate())) {
            throw new BusinessException(ErrorCode.MEALPLAN_WEEK_CHANGED);
        }

        // AI 호출 중 저장된 계획과 소진된 일일 이용 한도의 재확인
        ensureAbsent(userId, input.weekStartDate());
        usageService.ensureTotalAvailable(userId, today);

        // 생성에 사용한 조건과 재고 버전 유지, 저장 직전의 재고 버전으로 대체하지 않음
        Map<Long, Ingredient> ingredients = ingredients();
        MealPlan plan = new MealPlan(
                user,
                input.weekStartDate(),
                input.includeSoup(),
                snapshot.inventoryVersion(),
                selected(input.priorityIngredientIds(), ingredients, "priorityIngredientIds"),
                selected(input.preferredIngredientIds(), ingredients, "preferredIngredientIds")
        );

        // 전체 구성 검증은 생성 Service에서 완료, 저장 객체의 필수값과 필요량은 엔티티에서 검증
        for (var source : result.days()) {
            MealPlanDay day = new MealPlanDay(
                    plan,
                    source.weekday(),
                    source.type(),
                    amounts(source.readySides(), ingredients)
            );
            plan.addDay(day);
            // 국을 먼저 배치하고 조리 요리는 AI 응답 순서대로 표시
            int order = 0;
            if (source.soup() != null) {
                day.addMenu(menu(day, source.soup(), true, order++, ingredients));
            }
            for (var dish : source.dishes()) {
                day.addMenu(menu(day, dish, false, order++, ingredients));
            }
        }

        // 계획과 하위 구성 및 성공 횟수를 함께 반영하고 실패 시 모두 롤백
        mealPlanRepository.saveAndFlush(plan);
        usageService.increaseTotal(user, today);
        // AI 호출 중 재고가 삭제됐을 수 있으므로 현재 보유 여부를 다시 조회
        return response(userId, today, plan);
    }

    // 본인 소유 계획 확정, 반복 확정은 엔티티의 변경 없는 처리 재사용
    @Transactional
    public void confirm(Long userId, UUID sessionId, Long mealPlanId) {
        userService.lockCurrentSessionUser(userId, sessionId);
        MealPlan plan = mealPlanRepository.findByIdAndUserId(mealPlanId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.MEALPLAN_NOT_FOUND));
        plan.confirm();
    }

    // 대상 주의 기존 계획 교체 방지
    private void ensureAbsent(Long userId, LocalDate week) {
        if (mealPlanRepository.findByUserIdAndWeekStartDate(userId, week).isPresent()) {
            throw new BusinessException(ErrorCode.MEALPLAN_ALREADY_EXISTS);
        }
    }

    // 요청 조건의 중복과 미등록 ID를 필드별 오류로 변환
    private Set<Ingredient> selected(
            List<Long> ids,
            Map<Long, Ingredient> ingredients,
            String field
    ) {
        if (ids == null || ids.stream().anyMatch(Objects::isNull)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "추천 조건을 확인해 주세요.",
                    Map.of(field, "재료 목록과 항목은 필수입니다.")
            );
        }
        // 요청 순서대로 재료를 확인하고 미등록 ID와 중복 선택을 구분해 오류 안내
        Set<Ingredient> selected = new LinkedHashSet<>();
        for (Long id : ids) {
            Ingredient ingredient = ingredients.get(id);
            if (ingredient == null) {
                throw new BusinessException(
                        ErrorCode.INGREDIENT_NOT_FOUND,
                        ErrorCode.INGREDIENT_NOT_FOUND.getMessage(),
                        Map.of(field, "등록되지 않은 재료입니다.")
                );
            }
            if (!selected.add(ingredient)) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR,
                        "추천 조건을 확인해 주세요.",
                        Map.of(field, "같은 재료를 중복으로 선택할 수 없습니다.")
                );
            }
        }
        return selected;
    }

    // 재료 ID별 기준 정보의 일괄 구성
    private Map<Long, Ingredient> ingredients() {
        return ingredientRepository.findAll().stream().collect(Collectors.toMap(Ingredient::getId, item -> item));
    }

    // 검증된 AI 사용량을 저장 값 타입으로 변환
    private List<MealPlanIngredient> amounts(
            List<AiMealPlanResponse.Amount> source,
            Map<Long, Ingredient> ingredients
    ) {
        return source.stream()
                .map(amount -> new MealPlanIngredient(ingredients.get(amount.ingredientId()), amount.quantity()))
                .toList();
    }

    // 국과 조리 요리의 공통 메뉴 저장 정보 구성
    private MealPlanMenu menu(
            MealPlanDay day,
            AiMealPlanResponse.Dish source,
            boolean soup,
            int order,
            Map<Long, Ingredient> ingredients
    ) {
        return new MealPlanMenu(
                day,
                source.name(),
                source.estimatedMinutes(),
                soup,
                order,
                amounts(source.ingredients(), ingredients)
        );
    }

    // 날짜와 보유 여부, 저장본 및 이용 정보로 공통 응답 구성
    private CurrentMealPlanResponse response(Long userId, LocalDate today, MealPlan plan) {
        var dates = weekService.resolve(today);
        var usage = usageService.findTotalUsage(userId, today);
        return new CurrentMealPlanResponse(
                inventoryItemRepository.existsAvailableByUserId(userId),
                plan == null ? MealPlanStatus.NONE : plan.getStatus(),
                dates.weekStartDate(),
                dates.defaultSelectedDate(),
                plan == null ? null : planResponse(plan),
                usage.remainingCount(),
                usage.resetsAt()
        );
    }

    // 여러 메뉴 목록을 한꺼번에 조인하지 않고 요일과 메뉴를 나눠 일괄 조회
    private MealPlanResponse planResponse(MealPlan plan) {
        // 요일마다 메뉴 조회를 반복하지 않도록 전체 메뉴를 조회해 요일 ID별로 분류
        Map<Long, List<MealPlanMenu>> menus = new HashMap<>();
        for (MealPlanMenu menu : mealPlanMenuRepository.findAllWithIngredientsByMealPlanId(plan.getId())) {
            menus.computeIfAbsent(menu.getDay().getId(), id -> new ArrayList<>()).add(menu);
        }

        // 저장된 요일과 메뉴 순서를 유지하고 국을 별도 응답 필드로 분리
        List<MealPlanResponse.DayPlan> days = new ArrayList<>();
        for (MealPlanDay day : mealPlanDayRepository.findAllWithReadySidesByMealPlanId(plan.getId())) {
            List<MealPlanMenu> daily = menus.getOrDefault(day.getId(), List.of());
            MealPlanResponse.Menu soup = daily.stream()
                    .filter(MealPlanMenu::isSoup)
                    .map(this::menuResponse)
                    .findFirst()
                    .orElse(null);
            // 표시 날짜는 대상 주 월요일에서 계산하고 상비 반찬은 조리 시간 합산에서 제외
            days.add(new MealPlanResponse.DayPlan(
                    day.getWeekday(),
                    plan.getWeekStartDate().plusDays(day.getWeekday().getValue() - 1),
                    day.getType(),
                    daily.stream().mapToInt(MealPlanMenu::getEstimatedMinutes).sum(),
                    soup,
                    daily.stream().filter(menu -> !menu.isSoup()).map(this::menuResponse).toList(),
                    day.getReadySides().stream()
                            .sorted(Comparator.comparing(amount -> amount.getIngredient().getId()))
                            .map(this::amountResponse)
                            .toList()
            ));
        }
        // 재조회에도 같은 순서로 조건을 제공하기 위한 재료 ID 정렬
        return new MealPlanResponse(
                plan.getId(),
                plan.getPriorityIngredients().stream().map(Ingredient::getId).sorted().toList(),
                plan.getPreferredIngredients().stream().map(Ingredient::getId).sorted().toList(),
                plan.isIncludeSoup(),
                List.copyOf(days)
        );
    }

    // 저장된 메뉴의 식별자와 사용 재료 응답
    private MealPlanResponse.Menu menuResponse(MealPlanMenu menu) {
        return new MealPlanResponse.Menu(
                menu.getId(),
                menu.getName(),
                menu.getEstimatedMinutes(),
                menu.getIngredients().stream()
                        .sorted(Comparator.comparing(amount -> amount.getIngredient().getId()))
                        .map(this::amountResponse)
                        .toList()
        );
    }

    // 기준 단위를 사용하는 재료별 필요량 응답
    private MealPlanResponse.MenuIngredient amountResponse(MealPlanIngredient amount) {
        Ingredient ingredient = amount.getIngredient();
        return new MealPlanResponse.MenuIngredient(
                ingredient.getId(),
                ingredient.getName(),
                amount.getQuantity(),
                ingredient.getUnit().getSymbol()
        );
    }

    // 서버 기본 시간대에 의존하지 않는 한국 날짜 판정
    private LocalDate today() {
        return clock.instant().atZone(KOREA).toLocalDate();
    }

    // 트랜잭션 밖으로 전달할 AI 입력과 입력 확보 시점의 재고 버전
    public record GenerationSnapshot(AiMealPlanRequest input, long inventoryVersion) {
    }
}
