package com.dosirock.price.repository;

import com.dosirock.price.domain.PriceMapping;
import com.dosirock.price.domain.PriceSource;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

// 재료별 대표 가격 매핑의 저장과 조회를 담당하는 Repository
public interface PriceMappingRepository extends JpaRepository<PriceMapping, Long> {

    // 재료 ID에 해당하는 대표 가격 매핑 조회
    Optional<PriceMapping> findByIngredientId(Long ingredientId);

    // 재료 ID 목록에 해당하는 대표 가격 매핑 일괄 조회
    List<PriceMapping> findAllByIngredientIdIn(Collection<Long> ingredientIds);

    // 지정한 가격 출처들의 매핑 목록 조회, 단일 출처도 같은 메서드 사용
    List<PriceMapping> findAllBySourceIn(Collection<PriceSource> sources);
}
