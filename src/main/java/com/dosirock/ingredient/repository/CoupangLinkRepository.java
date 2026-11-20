package com.dosirock.ingredient.repository;

import com.dosirock.ingredient.domain.CoupangLink;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

// 부족 재료에 연결할 구매용 제휴 링크의 저장과 재료별 조회
public interface CoupangLinkRepository extends JpaRepository<CoupangLink, Long> {

    // 요청한 재료들의 구매 링크 일괄 조회, 미등록 재료는 결과에서 제외
    List<CoupangLink> findAllByIngredientIdIn(Collection<Long> ingredientIds);
}
