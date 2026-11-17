package com.dosirock.price.repository;

import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.price.domain.PriceHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

// 조사일별 가격 이력의 저장과 조회를 담당하는 Repository
public interface PriceHistoryRepository extends JpaRepository<PriceHistory, Long> {

    // 매핑의 실제 조사일이 가장 최근인 가격 이력 조회
    Optional<PriceHistory> findFirstByMappingIdOrderBySurveyDateDesc(Long mappingId);

    // 같은 조사일 재수집 시 갱신할 가격 이력 조회
    Optional<PriceHistory> findByMappingIdAndSurveyDate(Long mappingId, LocalDate surveyDate);

    // 매핑과 조사일, 기준 수량과 단위가 모두 일치하는 비교 가격 이력 조회
    Optional<PriceHistory> findByMappingIdAndSurveyDateAndBaseQuantityAndBaseUnit(
            Long mappingId,
            LocalDate surveyDate,
            BigDecimal baseQuantity,
            IngredientUnit baseUnit
    );
}
