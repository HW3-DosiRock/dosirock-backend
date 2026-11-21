package com.dosirock.cooking.repository;

import com.dosirock.cooking.domain.CookingRecord;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

// 사용자 소유 조리 기록과 계획별 완료 요일 조회
public interface CookingRecordRepository extends JpaRepository<CookingRecord, Long> {

    // 사용자와 계획 요일이 일치하는 완료 기록 조회
    Optional<CookingRecord> findByDayIdAndUserId(Long dayId, Long userId);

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
}
