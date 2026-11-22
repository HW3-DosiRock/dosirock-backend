package com.dosirock.cooking.service;

import com.dosirock.cooking.dto.CookingSummaryResponse;
import com.dosirock.cooking.repository.CookingRecordRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;

// 완료 당시 저장한 기록으로 한국 기준 이번 달 조리 횟수와 예상 절약액 조회
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CookingSummaryService {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    // 사용자와 실제 완료 시각 범위의 횟수 및 저장 금액 집계
    private final CookingRecordRepository recordRepository;
    // 한국 기준 이번 달 판정용 Clock
    private final Clock clock;

    // 인증된 사용자의 이번 달 조리 횟수와 예상 절약액 조회
    public CookingSummaryResponse getCurrentMonth(Long userId) {
        // 현재 시각을 한 번만 읽고 한국 기준 월 시작 이상, 다음 달 시작 미만으로 조회
        YearMonth month = YearMonth.from(clock.instant().atZone(KOREA));
        Instant from = month.atDay(1).atStartOfDay(KOREA).toInstant();
        Instant until = month.plusMonths(1).atDay(1).atStartOfDay(KOREA).toInstant();
        var summary = recordRepository.summarizeByUserIdAndCompletedAtRange(userId, from, until);

        // 현재 가격과 외식 기준 금액을 다시 적용하지 않고 완료 당시 절약액의 집계 결과 사용
        return new CookingSummaryResponse(
                month.toString(),
                summary.getCompletedCount(),
                summary.getEstimatedSavings(),
                summary.getPartialEstimationCount(),
                summary.getUnavailableEstimationCount()
        );
    }
}
