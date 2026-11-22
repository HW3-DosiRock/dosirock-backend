package com.dosirock.price.service;

import com.dosirock.external.kape.dto.KapePriceItem;
import com.dosirock.external.kape.exception.KapePriceException;
import com.dosirock.external.kape.exception.KapePriceException.Reason;
import com.dosirock.external.kape.service.KapePriceFetchService;
import com.dosirock.price.domain.KapePriceSelector;
import com.dosirock.price.domain.KapePriceSelector.Condition;
import com.dosirock.price.domain.KapePriceSelector.Selection;
import com.dosirock.price.domain.PriceMapping;
import com.dosirock.price.domain.PriceSource;
import com.dosirock.price.repository.PriceHistoryRepository;
import com.dosirock.price.repository.PriceMappingRepository;
import com.dosirock.price.service.KapePriceStorageService.CollectedPrice;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

// KAPE 재료별 최근 7일 가격 탐색과 7일 전 비교 가격 수신 및 가격 이력 저장 연결
@Service
@RequiredArgsConstructor
public class KapePriceCollectionService {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    // 당일을 포함한 가격 탐색 일수
    private static final int SEARCH_DAYS = 7;
    // 조사일과 지난주 비교 날짜의 간격
    private static final int COMPARISON_DAYS = 7;

    // 날짜와 품목별 요청의 일시적 오류 재시도
    private final KapePriceFetchService fetchService;
    // 새로 받은 가격 이력의 저장
    private final KapePriceStorageService storageService;
    // 재료 기준 정보를 함께 읽는 KAPE 가격 매핑 조회
    private final PriceMappingRepository mappingRepository;
    // 이전 날짜와 비교 날짜 이력의 존재 확인
    private final PriceHistoryRepository historyRepository;
    // 한국 기준 오늘 날짜 판정용 Clock
    private final Clock clock;

    // 외부 수신과 DB 확인은 트랜잭션 밖에서 마치고 새로 받은 가격만 저장 Service에서 한 번에 저장
    public Result collect() {
        LocalDate today = LocalDate.ofInstant(clock.instant(), KOREA);
        List<CollectedPrice> collected = new ArrayList<>();
        List<String> skippedIngredientNames = new ArrayList<>();

        for (PriceMapping mapping : mappingRepository.findAllBySourceIn(List.of(PriceSource.KAPE))) {
            Condition condition = new Condition(
                    mapping.getKapeJudgeKind(),
                    mapping.getKapeItemCode(),
                    mapping.getKapeGradeName(),
                    mapping.getIngredient().getUnit()
            );

            // 호출 실패와 같은 조건 중복 행은 이 재료만 탐색을 멈추고 기존 가격 유지
            Optional<LocalDate> surveyDate;
            try {
                surveyDate = latestSurveyDate(mapping, condition, today, collected);
            } catch (KapePriceException | IllegalStateException exception) {
                throwIfInterrupted(exception);
                surveyDate = Optional.empty();
            }
            if (surveyDate.isEmpty()) {
                skippedIngredientNames.add(mapping.getIngredient().getName());
                continue;
            }

            // 비교 가격을 받지 못해도 현재 가격은 저장하고 변동률만 계산하지 않음
            try {
                addComparison(mapping, condition, surveyDate.get().minusDays(COMPARISON_DAYS), collected);
            } catch (KapePriceException | IllegalStateException exception) {
                throwIfInterrupted(exception);
            }
        }
        return storageService.save(collected, skippedIngredientNames);
    }

    // 당일은 항상 다시 받고 이전 날짜는 DB 이력이 있으면 호출 없이 그 날짜를 조사일로 사용
    private Optional<LocalDate> latestSurveyDate(
            PriceMapping mapping,
            Condition condition,
            LocalDate today,
            List<CollectedPrice> collected
    ) {
        for (int days = 0; days < SEARCH_DAYS; days++) {
            LocalDate date = today.minusDays(days);
            if (days > 0 && historyRepository.findByMappingIdAndSurveyDate(mapping.getId(), date).isPresent()) {
                return Optional.of(date);
            }
            Optional<Selection> selection = fetch(condition, date);
            if (selection.isPresent()) {
                collected.add(new CollectedPrice(mapping, selection.get()));
                return Optional.of(date);
            }
        }
        return Optional.empty();
    }

    // 비교 날짜 이력이 DB에 없을 때만 수신하고 유효 가격이면 함께 저장
    private void addComparison(
            PriceMapping mapping,
            Condition condition,
            LocalDate date,
            List<CollectedPrice> collected
    ) {
        if (historyRepository.findByMappingIdAndSurveyDate(mapping.getId(), date).isPresent()) {
            return;
        }
        fetch(condition, date).ifPresent(selection -> collected.add(new CollectedPrice(mapping, selection)));
    }

    // 지정 날짜의 응답을 받아 도메인 입력 형식으로 바꾼 뒤 매핑 조건의 가격 선택
    private Optional<Selection> fetch(Condition condition, LocalDate date) {
        List<KapePriceSelector.Row> rows = fetchService.fetch(date, condition.judgeKind(), condition.itemCode())
                .stream()
                .map(this::row)
                .toList();
        return KapePriceSelector.select(condition, date, rows);
    }

    // 외부 응답 행을 같은 원문 값의 선택 입력으로 변환
    private KapePriceSelector.Row row(KapePriceItem item) {
        return new KapePriceSelector.Row(
                item.surveyDate(),
                item.judgeKind(),
                item.itemCode(),
                item.itemName(),
                item.gradeName(),
                item.unit(),
                item.price()
        );
    }

    // 중단은 다른 재료를 이어서 받지 않고 저장 없이 그대로 전달
    private static void throwIfInterrupted(RuntimeException exception) {
        if (exception instanceof KapePriceException failure && failure.getReason() == Reason.INTERRUPTED) {
            throw failure;
        }
    }

    // 수집 결과: 새로 저장한 이력 수, 같은 조사일을 갱신한 이력 수, 유효 가격이 없거나 호출에 실패해 기존 가격을 유지한 재료 이름
    public record Result(int created, int updated, List<String> skippedIngredientNames) {

        // 생성자: 건너뛴 재료 이름 목록의 불변 복사
        public Result {
            skippedIngredientNames = List.copyOf(skippedIngredientNames);
        }
    }
}
