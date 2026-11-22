package com.dosirock.cooking.repository;

import com.dosirock.cooking.domain.CookingRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

// 사용자 소유 조리 기록과 계획별 완료 요일 조회, 월간 조리 횟수와 절약액 및 탈퇴 시점 완료 횟수 집계
public interface CookingRecordRepository extends JpaRepository<CookingRecord, Long> {

    // 사용자와 계획 요일이 일치하는 완료 기록 조회
    Optional<CookingRecord> findByDayIdAndUserId(Long dayId, Long userId);

    // 사용자의 전체 조리 완료 기록 수 집계
    long countByUserId(Long userId);

    // 요일마다 따로 조회하지 않도록 계획에 속한 완료 요일 식별자 일괄 조회
    @Query("""
            SELECT record.day.id FROM CookingRecord record
            WHERE record.user.id = :userId AND record.day.mealPlan.id = :mealPlanId
            ORDER BY record.planDate
            """)
    List<Long> findCompletedDayIdsByUserIdAndMealPlanId(
            @Param("userId") Long userId,
            @Param("mealPlanId") Long mealPlanId
    );

    // 사용자별 완료 시각의 시작 이상, 종료 미만 범위에서 저장된 금액과 횟수 일괄 집계
    @Query("""
            SELECT COUNT(record) AS completedCount,
                   COALESCE(SUM(record.estimatedSavings), 0) AS estimatedSavings,
                   COALESCE(SUM(CASE WHEN record.estimationStatus =
                       com.dosirock.price.domain.CostEstimationStatus.PARTIAL THEN 1 ELSE 0 END), 0)
                       AS partialEstimationCount,
                   COALESCE(SUM(CASE WHEN record.estimationStatus =
                       com.dosirock.price.domain.CostEstimationStatus.UNAVAILABLE THEN 1 ELSE 0 END), 0)
                       AS unavailableEstimationCount
            FROM CookingRecord record
            WHERE record.user.id = :userId AND record.completedAt >= :from AND record.completedAt < :until
            """)
    MonthlySummary summarizeByUserIdAndCompletedAtRange(
            @Param("userId") Long userId,
            @Param("from") Instant from,
            @Param("until") Instant until
    );

    // 월간 조리 횟수와 절약액 집계 결과
    interface MonthlySummary {

        // 미산정을 포함한 전체 조리 완료 횟수
        long getCompletedCount();

        // 미산정(null)을 제외한 저장 절약액 합계, 합산할 금액이 없으면 0
        BigDecimal getEstimatedSavings();

        // 일부 재료의 가격만 반영한 기록 수
        long getPartialEstimationCount();

        // 재료비를 산정하지 못해 절약액 합계에서 제외한 기록 수
        long getUnavailableEstimationCount();
    }
}
