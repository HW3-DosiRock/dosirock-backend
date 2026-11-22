package com.dosirock.price.service;

import com.dosirock.external.at.dto.AtPriceItem;
import com.dosirock.external.at.service.AtPriceFetchService;
import com.dosirock.price.domain.AtPriceSelector;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

// aT 소매가격 수신과 재료별 가격 이력 저장 연결
@Service
@RequiredArgsConstructor
public class AtPriceCollectionService {

    // 전체 페이지 수신과 일시적 오류 재시도
    private final AtPriceFetchService fetchService;
    // 재료별 가격 선택과 가격 이력 저장
    private final AtPriceStorageService storageService;

    // 외부 수신은 트랜잭션 밖에서 마치고 저장만 짧은 트랜잭션으로 처리, 수신 실패 시 저장 없이 실패 전달
    public Result collect() {
        // 외부 호출 동안 DB 연결을 잡지 않도록 저장 Service 호출 전에 전체 페이지 수신
        List<AtPriceItem> items = fetchService.fetchAll();

        // 도메인 선택 규칙이 외부 응답 형식에 의존하지 않도록 같은 원문 값의 입력 형식으로 변환
        List<AtPriceSelector.Row> rows = items.stream()
                .map(item -> new AtPriceSelector.Row(
                        item.surveyDate(),
                        item.seCode(),
                        item.categoryCode(),
                        item.itemCode(),
                        item.itemName(),
                        item.varietyCode(),
                        item.varietyName(),
                        item.gradeCode(),
                        item.gradeName(),
                        item.unit(),
                        item.unitSize(),
                        item.price(),
                        item.weekAgoPrice()
                ))
                .toList();
        return storageService.save(rows);
    }

    // 수집 결과: 새로 저장한 이력 수, 같은 조사일을 갱신한 이력 수, 유효 후보가 없어 기존 가격을 유지한 재료 이름
    public record Result(int created, int updated, List<String> skippedIngredientNames) {

        // 생성자: 건너뛴 재료 이름 목록의 불변 복사
        public Result {
            skippedIngredientNames = List.copyOf(skippedIngredientNames);
        }
    }
}
