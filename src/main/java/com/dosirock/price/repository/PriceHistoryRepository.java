package com.dosirock.price.repository;

import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.price.domain.PriceHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

// 조사일별 가격 이력의 저장과 조회를 담당하는 Repository
public interface PriceHistoryRepository extends JpaRepository<PriceHistory, Long> {

    // 매핑별 실제 조사일이 가장 최근인 가격 이력 일괄 조회, 이력이 없는 매핑은 결과에서 제외
    @Query("""
            SELECT history FROM PriceHistory history
            JOIN FETCH history.mapping
            WHERE history.mapping.id IN :mappingIds
              AND history.surveyDate = (
                  SELECT MAX(latest.surveyDate) FROM PriceHistory latest
                  WHERE latest.mapping.id = history.mapping.id
              )
            """)
    List<PriceHistory> findLatestSurveyHistories(@Param("mappingIds") Collection<Long> mappingIds);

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
