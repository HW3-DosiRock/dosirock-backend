package com.dosirock.price.service;

import com.dosirock.external.at.AtPriceClient;
import com.dosirock.external.at.exception.AtPriceException;
import com.dosirock.external.kape.KapePriceClient;
import com.dosirock.external.kape.exception.KapePriceException;
import com.dosirock.price.domain.PriceSource;
import com.dosirock.price.repository.PriceHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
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

// aT와 KAPE 가격의 매일 예약 수집, 실패한 출처의 같은 날 재실행, 첫 배포의 즉시 수집과 출처별 결과 로그 기록
// app.scheduling.enabled=false인 테스트에서는 예약 실행과 앱 시작 시 수집 모두 제외
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(
        name = "app.scheduling.enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class DailyPriceCollectionService {

    // 수집 결과와 실패 원인 기록, 예외 메시지는 남기지 않음
    private static final Logger log = LoggerFactory.getLogger(DailyPriceCollectionService.class);
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    // aT 전체 수신과 가격 이력 저장
    private final AtPriceCollectionService atCollectionService;
    // KAPE 날짜 탐색과 가격 이력 저장
    private final KapePriceCollectionService kapeCollectionService;
    // 수집 한 번의 실제 aT 요청 수 계산
    private final AtPriceClient atClient;
    // 수집 한 번의 실제 KAPE 요청 수 계산
    private final KapePriceClient kapeClient;
    // 앱 시작 시 출처별 가격 이력 존재 확인
    private final PriceHistoryRepository historyRepository;
    // 한국 기준 수집일 판정용 Clock
    private final Clock clock;
    // 출처별 마지막 성공 수집일, 앱 재시작 시 초기화
    private final Map<PriceSource, LocalDate> lastSuccessDates = new ConcurrentHashMap<>();

    // 한국 시간 06:00부터 09:00까지 매시 정각 실행, 당일 성공한 출처는 건너뛰어 06:00 실패한 출처만 재실행
    @Scheduled(cron = "0 0 6-9 * * *", zone = "Asia/Seoul")
    public void collect() {
        LocalDate today = LocalDate.ofInstant(clock.instant(), KOREA);
        if (!today.equals(lastSuccessDates.get(PriceSource.AT)) && collectAt()) {
            lastSuccessDates.put(PriceSource.AT, today);
        }
        // 중단은 앱 종료 중이므로 다음 출처를 받지 않음
        if (Thread.currentThread().isInterrupted()) {
            return;
        }
        if (!today.equals(lastSuccessDates.get(PriceSource.KAPE)) && collectKape()) {
            lastSuccessDates.put(PriceSource.KAPE, today);
        }
    }

    // 앱 시작 완료 시 가격 이력이 하나도 없는 출처만 바로 수집
    // 성공일을 기록하지 않아 그날 06:00 예약 수집은 그대로 실행
    @EventListener(ApplicationReadyEvent.class)
    public void collectWithoutHistory() {
        if (!historyRepository.existsByMappingSource(PriceSource.AT)) {
            collectAt();
        }
        if (Thread.currentThread().isInterrupted()) {
            return;
        }
        if (!historyRepository.existsByMappingSource(PriceSource.KAPE)) {
            collectKape();
        }
    }

    // aT 수집과 결과 로그, 성공 여부 반환
    private boolean collectAt() {
        return collectSource(PriceSource.AT, atClient::requestCount, () -> {
            var result = atCollectionService.collect();
            return new Summary(result.created(), result.updated(), result.skippedIngredientNames());
        });
    }

    // KAPE 수집과 결과 로그, 성공 여부 반환
    private boolean collectKape() {
        return collectSource(PriceSource.KAPE, kapeClient::requestCount, () -> {
            var result = kapeCollectionService.collect();
            return new Summary(result.created(), result.updated(), result.skippedIngredientNames());
        });
    }

    // 한 출처의 수집과 결과 로그, 실패해도 예외를 던지지 않아 다른 출처 수집과 다음 예약 실행 유지
    private boolean collectSource(PriceSource source, LongSupplier requestCount, Supplier<Summary> collector) {
        long before = requestCount.getAsLong();
        try {
            Summary summary = collector.get();
            log.info(
                    "{} 가격 수집 완료: 생성 {}건, 갱신 {}건, 건너뛴 재료 {}, 호출 {}회",
                    source,
                    summary.created(),
                    summary.updated(),
                    summary.skippedIngredientNames(),
                    requestCount.getAsLong() - before
            );
            return true;
        } catch (RuntimeException exception) {
            // 예외 메시지와 원인에는 요청 주소나 외부 응답이 들어갈 수 있어 실패 구분만 기록
            log.warn(
                    "{} 가격 수집 실패: {}, 호출 {}회",
                    source,
                    reason(exception),
                    requestCount.getAsLong() - before
            );
            return false;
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
