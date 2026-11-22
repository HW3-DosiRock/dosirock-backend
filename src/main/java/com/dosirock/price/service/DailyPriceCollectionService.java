package com.dosirock.price.service;

import com.dosirock.external.at.AtPriceClient;
import com.dosirock.external.at.exception.AtPriceException;
import com.dosirock.external.kape.KapePriceClient;
import com.dosirock.external.kape.exception.KapePriceException;
import com.dosirock.price.domain.PriceSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

// aT와 KAPE 가격의 매일 예약 수집, 실패한 출처의 같은 날 재실행과 출처별 결과 로그 기록
@Slf4j
@Service
@RequiredArgsConstructor
public class DailyPriceCollectionService {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    // aT 전체 수신과 가격 이력 저장
    private final AtPriceCollectionService atCollectionService;
    // KAPE 날짜 탐색과 가격 이력 저장
    private final KapePriceCollectionService kapeCollectionService;
    // 수집 한 번의 실제 aT 요청 수 계산
    private final AtPriceClient atClient;
    // 수집 한 번의 실제 KAPE 요청 수 계산
    private final KapePriceClient kapeClient;
    // 한국 기준 수집일 판정용 Clock
    private final Clock clock;
    // 출처별 마지막 성공 수집일, 앱 재시작 시 초기화
    private final Map<PriceSource, LocalDate> lastSuccessDates = new ConcurrentHashMap<>();

    // 한국 시간 06:00부터 09:00까지 매시 정각 실행, 당일 성공한 출처는 건너뛰어 06:00 실패한 출처만 재실행
    @Scheduled(cron = "0 0 6-9 * * *", zone = "Asia/Seoul")
    public void collect() {
        LocalDate today = LocalDate.ofInstant(clock.instant(), KOREA);
        collectSource(PriceSource.AT, today, atClient::requestCount, () -> {
            var result = atCollectionService.collect();
            return new Summary(result.created(), result.updated(), result.skippedIngredientNames());
        });
        // 중단은 앱 종료 중이므로 다음 출처를 받지 않음
        if (Thread.currentThread().isInterrupted()) {
            return;
        }
        collectSource(PriceSource.KAPE, today, kapeClient::requestCount, () -> {
            var result = kapeCollectionService.collect();
            return new Summary(result.created(), result.updated(), result.skippedIngredientNames());
        });
    }

    // 한 출처의 수집과 결과 로그, 실패해도 예외를 던지지 않아 다른 출처 수집과 다음 예약 실행 유지
    private void collectSource(PriceSource source, LocalDate today, LongSupplier requestCount, Supplier<Summary> collector) {
        if (today.equals(lastSuccessDates.get(source))) {
            return;
        }
        long before = requestCount.getAsLong();
        try {
            Summary summary = collector.get();
            lastSuccessDates.put(source, today);
            log.info(
                    "{} 가격 수집 완료: 생성 {}건, 갱신 {}건, 건너뛴 재료 {}, 호출 {}회",
                    source,
                    summary.created(),
                    summary.updated(),
                    summary.skippedIngredientNames(),
                    requestCount.getAsLong() - before
            );
        } catch (RuntimeException exception) {
            // 예외 메시지와 원인에는 요청 주소나 외부 응답이 들어갈 수 있어 실패 구분만 기록
            log.warn(
                    "{} 가격 수집 실패: {}, 호출 {}회",
                    source,
                    reason(exception),
                    requestCount.getAsLong() - before
            );
        }
    }

    // 외부 호출 실패는 실패 원인, 그 밖의 실패는 예외 종류만 반환
    private static String reason(RuntimeException exception) {
        if (exception instanceof AtPriceException failure) {
            return failure.getReason().name();
        }
        if (exception instanceof KapePriceException failure) {
            return failure.getReason().name();
        }
        return exception.getClass().getSimpleName();
    }

    // 출처별 수집 결과의 공통 로그 항목
    private record Summary(int created, int updated, List<String> skippedIngredientNames) {
    }
}
