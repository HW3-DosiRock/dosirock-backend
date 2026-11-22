package com.dosirock.price.service;

import com.dosirock.price.domain.AtPriceSelector;
import com.dosirock.price.domain.AtPriceSelector.Condition;
import com.dosirock.price.domain.AtPriceSelector.Previous;
import com.dosirock.price.domain.AtPriceSelector.Selection;
import com.dosirock.price.domain.PriceHistory;
import com.dosirock.price.domain.PriceMapping;
import com.dosirock.price.domain.PriceSource;
import com.dosirock.price.repository.PriceHistoryRepository;
import com.dosirock.price.repository.PriceMappingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

// aT 응답 행의 재료별 가격 선택과 가격 이력 생성 및 같은 조사일 갱신
@Service
@RequiredArgsConstructor
public class AtPriceStorageService {

    // 재료 기준 정보를 함께 읽는 aT 가격 매핑 조회
    private final PriceMappingRepository mappingRepository;
    // 직전 이력과 같은 조사일 이력의 조회 및 새 이력 저장
    private final PriceHistoryRepository historyRepository;
    // 가격 이력의 서버 수집 시각 기록용 Clock
    private final Clock clock;

    // 모든 aT 매핑의 가격 선택과 저장을 한 트랜잭션으로 처리, 유효 후보가 없는 재료는 기존 이력 유지
    @Transactional
    public AtPriceCollectionService.Result save(List<AtPriceSelector.Row> rows) {
        // 한 번의 수집에 같은 수집 시각을 적용
        Instant fetchedAt = clock.instant();
        List<PriceMapping> mappings = mappingRepository.findAllBySourceIn(List.of(PriceSource.AT));

        // 기존 품종과 규격 우선 선택에 쓸 매핑별 최신 조사일 이력을 한 번에 조회
        Map<Long, PriceHistory> latestHistories = historyRepository.findLatestSurveyHistories(
                        mappings.stream().map(PriceMapping::getId).toList()
                ).stream()
                .collect(Collectors.toMap(history -> history.getMapping().getId(), Function.identity()));

        int created = 0;
        int updated = 0;
        List<String> skippedIngredientNames = new ArrayList<>();
        for (PriceMapping mapping : mappings) {
            Optional<Selection> selection = AtPriceSelector.select(
                    condition(mapping),
                    previous(latestHistories.get(mapping.getId())),
                    rows
            );
            // 유효 후보가 없으면 새 이력을 만들지 않아 마지막 정상 가격과 조사일 유지
            if (selection.isEmpty()) {
                skippedIngredientNames.add(mapping.getIngredient().getName());
                continue;
            }

            // 같은 매핑과 조사일 이력은 재수집 값으로 갱신하고, 다른 조사일이면 새 이력 추가
            Selection selected = selection.get();
            Optional<PriceHistory> sameDate = historyRepository.findByMappingIdAndSurveyDate(
                    mapping.getId(),
                    selected.surveyDate()
            );
            if (sameDate.isPresent()) {
                update(sameDate.get(), selected, fetchedAt);
                updated++;
            } else {
                historyRepository.save(create(mapping, selected, fetchedAt));
                created++;
            }
        }
        return new AtPriceCollectionService.Result(created, updated, skippedIngredientNames);
    }

    // 매핑의 aT 조회 조건과 재료 계산 단위로 선택 조건 구성
    private Condition condition(PriceMapping mapping) {
        return new Condition(
                mapping.getAtSeCode(),
                mapping.getAtCategoryCode(),
                mapping.getAtItemCode(),
                mapping.getAtVarietyCode(),
                mapping.getAtGradeCode(),
                mapping.getIngredient().getUnit()
        );
    }

    // 직전 이력의 선택 품종과 원본 규격, 이력이 없으면 null
    private Previous previous(PriceHistory history) {
        if (history == null) {
            return null;
        }
        return new Previous(
                history.getSelectedVarietyCode(),
                history.getRawUnit(),
                history.getRawUnitSize()
        );
    }

    // 선택 결과로 새 가격 이력 생성, aT 자료에는 기준 제품명과 조사 근거 및 원산지 설명이 없어 null
    private PriceHistory create(PriceMapping mapping, Selection selected, Instant fetchedAt) {
        return new PriceHistory(
                mapping,
                selected.surveyDate(),
                selected.price(),
                selected.baseQuantity(),
                selected.baseUnit(),
                selected.weekAgoPrice(),
                fetchedAt,
                null,
                null,
                selected.itemCode(),
                selected.itemName(),
                selected.varietyCode(),
                selected.varietyName(),
                selected.gradeCode(),
                selected.gradeName(),
                null,
                selected.rawUnit(),
                selected.rawUnitSize()
        );
    }

    // 같은 조사일 이력의 가격과 규격 및 선택값을 재수집 값으로 교체
    private void update(PriceHistory history, Selection selected, Instant fetchedAt) {
        history.updateObservation(
                selected.price(),
                selected.baseQuantity(),
                selected.baseUnit(),
                selected.weekAgoPrice(),
                fetchedAt,
                null,
                null,
                selected.itemCode(),
                selected.itemName(),
                selected.varietyCode(),
                selected.varietyName(),
                selected.gradeCode(),
                selected.gradeName(),
                null,
                selected.rawUnit(),
                selected.rawUnitSize()
        );
    }
}
