package com.dosirock.price.service;

import com.dosirock.price.domain.KapePriceSelector.Selection;
import com.dosirock.price.domain.PriceHistory;
import com.dosirock.price.domain.PriceMapping;
import com.dosirock.price.repository.PriceHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

// KAPE에서 새로 받은 가격의 가격 이력 생성과 같은 조사일 갱신
@Service
@RequiredArgsConstructor
public class KapePriceStorageService {

    // 같은 조사일 이력의 조회와 새 이력 저장
    private final PriceHistoryRepository historyRepository;
    // 가격 이력의 서버 수집 시각 기록용 Clock
    private final Clock clock;

    // 새로 받은 가격 전체를 한 트랜잭션으로 저장, 하나라도 실패하면 모두 롤백
    @Transactional
    public KapePriceCollectionService.Result save(List<CollectedPrice> prices, List<String> skippedIngredientNames) {
        // 한 번의 수집에 같은 수집 시각을 적용
        Instant fetchedAt = clock.instant();

        int created = 0;
        int updated = 0;
        for (CollectedPrice price : prices) {
            // 같은 매핑과 조사일 이력은 재수집 값으로 갱신하고, 다른 조사일이면 새 이력 추가
            Selection selected = price.selection();
            Optional<PriceHistory> sameDate = historyRepository.findByMappingIdAndSurveyDate(
                    price.mapping().getId(),
                    selected.surveyDate()
            );
            if (sameDate.isPresent()) {
                update(sameDate.get(), selected, fetchedAt);
                updated++;
            } else {
                historyRepository.save(create(price.mapping(), selected, fetchedAt));
                created++;
            }
        }
        return new KapePriceCollectionService.Result(created, updated, skippedIngredientNames);
    }

    // 선택 결과로 새 가격 이력 생성, KAPE 자료에 없는 제품명과 조사 근거, 품종, 등급 코드와 규격 원문은 null
    private PriceHistory create(PriceMapping mapping, Selection selected, Instant fetchedAt) {
        return new PriceHistory(
                mapping,
                selected.surveyDate(),
                selected.price(),
                selected.baseQuantity(),
                selected.baseUnit(),
                null,
                fetchedAt,
                null,
                null,
                selected.itemCode(),
                selected.itemName(),
                null,
                null,
                null,
                selected.gradeName(),
                selected.rawUnit(),
                null
        );
    }

    // 같은 조사일 이력의 가격과 선택값을 재수집 값으로 교체
    private void update(PriceHistory history, Selection selected, Instant fetchedAt) {
        history.updateObservation(
                selected.price(),
                selected.baseQuantity(),
                selected.baseUnit(),
                null,
                fetchedAt,
                null,
                null,
                selected.itemCode(),
                selected.itemName(),
                null,
                null,
                null,
                selected.gradeName(),
                selected.rawUnit(),
                null
        );
    }

    // 저장할 가격: 재료 기준 정보를 함께 읽은 매핑과 선택 결과
    public record CollectedPrice(PriceMapping mapping, Selection selection) {
    }
}
