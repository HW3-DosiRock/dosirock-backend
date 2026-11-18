package com.dosirock.price.service;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.price.domain.CostEstimate;
import com.dosirock.price.domain.IngredientAmount;
import com.dosirock.price.domain.IngredientPrice;
import com.dosirock.price.domain.PriceCalculator;
import com.dosirock.price.domain.PriceChangeDirection;
import com.dosirock.price.domain.PriceHistory;
import com.dosirock.price.domain.PriceMapping;
import com.dosirock.price.domain.PriceSource;
import com.dosirock.price.domain.PriceStatus;
import com.dosirock.price.repository.PriceHistoryRepository;
import com.dosirock.price.repository.PriceMappingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

// DB의 최신 가격 조회와 한국 날짜 기준 상태 판정, 사용량 및 부족 수량의 비용 계산
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PriceService {

    // 날짜 판정과 화면 표시 기준 시간대
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    // 오래된 자료 안내 기준: 조사일 경과 30일 초과
    private static final long STALE_AFTER_DAYS = 30;
    // 가격 정보 없음 기준: 조사일 경과 365일 초과
    private static final long UNAVAILABLE_AFTER_DAYS = 365;

    // 가격 이력이 없어도 단위와 허용 소수 자릿수를 검증할 재료 기준 정보
    private final IngredientRepository ingredientRepository;
    // 요청한 재료들의 가격 출처와 매핑 ID 일괄 조회
    private final PriceMappingRepository priceMappingRepository;
    // 최신 조사일 이력과 KAPE의 정확한 비교 날짜 이력 조회
    private final PriceHistoryRepository priceHistoryRepository;
    // 조사일 경과일 계산에 사용할 한국 날짜 판정용 Clock
    private final Clock clock;

    // 유효한 요청 재료마다 가격 또는 가격 없음 결과를 반환하는 내부 가격 조회
    public Map<Long, IngredientPrice> findPrices(Collection<Long> ingredientIds) {
        Map<Long, Ingredient> ingredients = findIngredients(ingredientIds);
        return findValidatedPrices(ingredients.keySet());
    }

    // 0 초과 레시피 사용량의 예상 재료비 계산, 보유 여부와 관계없이 전체 사용량 적용
    public CostEstimate estimateRecipeCost(List<IngredientAmount> amounts) {
        validateAmounts(amounts);
        for (IngredientAmount amount : amounts) {
            if (amount.quantity().signum() == 0) {
                throw new IllegalArgumentException("레시피 사용 수량은 0보다 커야 합니다.");
            }
        }
        return estimateCost(amounts);
    }

    // 이미 계산된 부족 수량의 비용 산정, 0인 항목은 가격 누락 판정에서도 제외
    public CostEstimate estimateShortageCost(List<IngredientAmount> amounts) {
        validateAmounts(amounts);
        List<IngredientAmount> positiveAmounts = amounts.stream()
                .filter(amount -> amount.quantity().signum() > 0)
                .toList();
        return estimateCost(positiveAmounts);
    }

    // 존재하지 않는 재료를 가격 부재와 구분하기 위한 재료 기준 정보 일괄 조회
    private Map<Long, Ingredient> findIngredients(Collection<Long> ingredientIds) {
        if (ingredientIds == null) {
            throw new IllegalArgumentException("재료 ID 목록은 null일 수 없습니다.");
        }
        if (ingredientIds.isEmpty()) {
            return Map.of();
        }
        for (Long ingredientId : ingredientIds) {
            if (ingredientId == null) {
                throw new IllegalArgumentException("재료 ID는 null일 수 없습니다.");
            }
        }

        Map<Long, Ingredient> ingredients = new HashMap<>();
        for (Ingredient ingredient : ingredientRepository.findAllById(ingredientIds)) {
            ingredients.put(ingredient.getId(), ingredient);
        }
        for (Long ingredientId : ingredientIds) {
            if (!ingredients.containsKey(ingredientId)) {
                throw new IllegalArgumentException("등록되지 않은 재료 ID: " + ingredientId);
            }
        }
        return ingredients;
    }

    // 수량 0을 제외하기 전에 필수값과 중복 ID, 단위 및 허용 소수 자릿수 검증
    private void validateAmounts(List<IngredientAmount> amounts) {
        if (amounts == null) {
            throw new IllegalArgumentException("계산 입력 목록은 null일 수 없습니다.");
        }
        Set<Long> ingredientIds = new HashSet<>();
        for (IngredientAmount amount : amounts) {
            if (amount == null || amount.ingredientId() == null || amount.quantity() == null || amount.unit() == null) {
                throw new IllegalArgumentException("계산 항목과 재료 ID, 수량, 단위는 null일 수 없습니다.");
            }
            if (!ingredientIds.add(amount.ingredientId())) {
                throw new IllegalArgumentException("계산 입력에 같은 재료 ID를 중복해서 넣을 수 없습니다.");
            }
            if (amount.quantity().signum() < 0) {
                throw new IllegalArgumentException("계산 수량은 음수일 수 없습니다.");
            }
        }

        Map<Long, Ingredient> ingredients = findIngredients(ingredientIds);
        for (IngredientAmount amount : amounts) {
            Ingredient ingredient = ingredients.get(amount.ingredientId());
            if (amount.unit() != ingredient.getUnit()) {
                throw new IllegalArgumentException("계산 단위는 재료 단위와 같아야 합니다.");
            }
            // 끝자리 0은 수량을 바꾸지 않으므로 제거하고, 정수의 음수 scale은 0자리로 해석
            int decimalPlaces = Math.max(amount.quantity().stripTrailingZeros().scale(), 0);
            if (decimalPlaces > ingredient.getDecimalPlaces()) {
                throw new IllegalArgumentException("재료의 허용 소수 자릿수를 초과한 수량입니다.");
            }
        }
    }

    // 입력 검증을 마친 재료들의 매핑과 최신 이력을 조회하고 가격 부재도 결과에 포함
    private Map<Long, IngredientPrice> findValidatedPrices(Collection<Long> ingredientIds) {
        if (ingredientIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, PriceMapping> mappings = new HashMap<>();
        List<Long> mappingIds = new ArrayList<>();
        for (PriceMapping mapping : priceMappingRepository.findAllByIngredientIdIn(ingredientIds)) {
            mappings.put(mapping.getIngredient().getId(), mapping);
            mappingIds.add(mapping.getId());
        }

        // 모든 허용 재료에 필요한 대표 매핑의 누락은 정상적인 가격 이력 부재와 구분
        for (Long ingredientId : ingredientIds) {
            if (!mappings.containsKey(ingredientId)) {
                throw new IllegalStateException("재료의 대표 가격 매핑이 없습니다. 재료 ID: " + ingredientId);
            }
        }

        Map<Long, PriceHistory> histories = new HashMap<>();
        for (PriceHistory history : priceHistoryRepository.findLatestSurveyHistories(mappingIds)) {
            histories.put(history.getMapping().getId(), history);
        }

        // 주입된 Clock의 시간대와 관계없이 업무 기준인 한국 날짜로 변환
        LocalDate today = clock.instant().atZone(KOREA).toLocalDate();
        Map<Long, IngredientPrice> prices = new HashMap<>();
        for (Long ingredientId : ingredientIds) {
            PriceMapping mapping = mappings.get(ingredientId);
            PriceHistory history = histories.get(mapping.getId());
            if (history == null) {
                prices.put(ingredientId, IngredientPrice.unavailable(
                        ingredientId,
                        mapping.getSource(),
                        null
                ));
            } else {
                prices.put(ingredientId, toIngredientPrice(ingredientId, history, today));
            }
        }
        return Map.copyOf(prices);
    }

    // 확인된 조사일은 유지하고 사용할 수 있는 가격만 표시값과 비교 정보 구성
    private IngredientPrice toIngredientPrice(
            Long ingredientId,
            PriceHistory history,
            LocalDate today
    ) {
        PriceMapping mapping = history.getMapping();
        long elapsedDays = ChronoUnit.DAYS.between(history.getSurveyDate(), today);
        if (elapsedDays > UNAVAILABLE_AFTER_DAYS) {
            return IngredientPrice.unavailable(ingredientId, mapping.getSource(), history.getSurveyDate());
        }
        PriceStatus status = elapsedDays > STALE_AFTER_DAYS ? PriceStatus.STALE : PriceStatus.AVAILABLE;

        BigDecimal changeRate = null;
        if (mapping.getSource() == PriceSource.AT || mapping.getSource() == PriceSource.KAPE) {
            changeRate = PriceCalculator.calculateChangeRate(history.getPrice(), findComparisonPrice(history));
        }
        PriceChangeDirection direction = null;
        if (changeRate != null) {
            direction = switch (changeRate.signum()) {
                case 1 -> PriceChangeDirection.UP;
                case -1 -> PriceChangeDirection.DOWN;
                default -> PriceChangeDirection.UNCHANGED;
            };
        }

        return new IngredientPrice(
                ingredientId,
                mapping.getSource(),
                status,
                history.getPrice(),
                history.getPrice().setScale(0, RoundingMode.HALF_UP),
                history.getBaseQuantity(),
                history.getBaseUnit(),
                history.getRawUnit(),
                history.getRawUnitSize(),
                history.getSurveyDate(),
                changeRate,
                direction
        );
    }

    // aT의 같은 행 비교값과 KAPE의 같은 규격, 정확한 비교 날짜의 DB 이력 구분
    private BigDecimal findComparisonPrice(PriceHistory history) {
        if (history.getMapping().getSource() == PriceSource.AT) {
            return history.getWeekAgoPrice();
        }
        return priceHistoryRepository.findByMappingIdAndSurveyDateAndBaseQuantityAndBaseUnit(
                        history.getMapping().getId(),
                        history.getSurveyDate().minusDays(7),
                        history.getBaseQuantity(),
                        history.getBaseUnit()
                )
                .map(PriceHistory::getPrice)
                .orElse(null);
    }

    // 가격이 있는 항목의 비용과 입력 순서의 누락 목록을 공통 계산기에 전달
    private CostEstimate estimateCost(List<IngredientAmount> amounts) {
        if (amounts.isEmpty()) {
            return PriceCalculator.estimate(Map.of(), List.of());
        }
        Map<Long, IngredientPrice> prices = findValidatedPrices(amounts.stream()
                .map(IngredientAmount::ingredientId)
                .toList());
        Map<Long, BigDecimal> costs = new HashMap<>();
        List<Long> missingIds = new ArrayList<>();
        for (IngredientAmount amount : amounts) {
            IngredientPrice price = prices.get(amount.ingredientId());
            if (price.status() == PriceStatus.UNAVAILABLE) {
                missingIds.add(amount.ingredientId());
            } else {
                costs.put(amount.ingredientId(), PriceCalculator.calculateCost(
                        price.price(),
                        price.baseQuantity(),
                        amount.quantity()
                ));
            }
        }
        return PriceCalculator.estimate(costs, missingIds);
    }
}
