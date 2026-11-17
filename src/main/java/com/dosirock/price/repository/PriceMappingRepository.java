package com.dosirock.price.repository;

import com.dosirock.price.domain.PriceMapping;
import org.springframework.data.jpa.repository.JpaRepository;

// 재료별 대표 가격 매핑의 저장과 조회를 담당하는 Repository
public interface PriceMappingRepository extends JpaRepository<PriceMapping, Long> {
}
