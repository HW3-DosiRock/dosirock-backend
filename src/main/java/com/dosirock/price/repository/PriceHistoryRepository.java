package com.dosirock.price.repository;

import com.dosirock.price.domain.PriceHistory;
import org.springframework.data.jpa.repository.JpaRepository;

// 조사일별 가격 이력의 저장과 조회를 담당하는 Repository
public interface PriceHistoryRepository extends JpaRepository<PriceHistory, Long> {
}
