package com.dosirock.external.kape.service;

import com.dosirock.external.kape.KapePriceClient;
import com.dosirock.external.kape.dto.KapePriceItem;
import com.dosirock.external.kape.exception.KapePriceException;
import com.dosirock.external.kape.exception.KapePriceException.Reason;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

// KAPE 날짜와 품목별 요청의 일시적 오류 재시도
@Service
public class KapePriceFetchService {

    // 최초 1회와 추가 2회를 합산한 요청별 호출 상한
    private static final int MAX_ATTEMPTS = 3;
    // 첫 번째와 두 번째 추가 호출 전 기본 대기
    private static final List<Duration> RETRY_WAITS = List.of(Duration.ofSeconds(1), Duration.ofSeconds(2));
    // 기본 대기에 더하는 무작위 지연의 상한
    private static final Duration MAX_JITTER = Duration.ofMillis(500);

    // 재시도 없이 요청을 1회만 보내는 외부 통신
    private final KapePriceClient client;
    // 재시도 대기, 테스트에서는 실제 대기 없이 기록
    private final Consumer<Duration> sleeper;
    // 기본 대기에 더할 무작위 지연, 테스트에서는 고정값으로 교체
    private final Supplier<Duration> jitter;

    // 생성자: 운영용 중단 가능한 대기 함수와 무작위 지연 연결
    @Autowired
    public KapePriceFetchService(KapePriceClient client) {
        this(client, KapePriceFetchService::sleep, KapePriceFetchService::randomJitter);
    }

    // 생성자: 재시도 경계 테스트용 대기 함수와 지연 전달
    KapePriceFetchService(KapePriceClient client, Consumer<Duration> sleeper, Supplier<Duration> jitter) {
        this.client = client;
        this.sleeper = sleeper;
        this.jitter = jitter;
    }

    // 지정 날짜와 축종 및 품목의 행 목록 수신, 재시도 횟수는 요청마다 따로 계산
    public List<KapePriceItem> fetch(LocalDate date, String judgeKind, String itemCode) {
        int attempts = 0;
        while (true) {
            attempts++;
            if (Thread.currentThread().isInterrupted()) {
                throw new KapePriceException(Reason.INTERRUPTED);
            }
            try {
                return client.fetch(date, judgeKind, itemCode);
            } catch (KapePriceException exception) {
                if (exception.getReason() == Reason.INTERRUPTED) {
                    Thread.currentThread().interrupt();
                    throw exception;
                }
                if (!exception.isRetryable() || attempts == MAX_ATTEMPTS) {
                    throw exception;
                }
                sleeper.accept(RETRY_WAITS.get(attempts - 1).plus(jitter.get()));
            }
        }
    }

    // 운영 무작위 지연, 0 이상 최대 지연 이하의 밀리초 단위
    static Duration randomJitter() {
        return Duration.ofMillis(ThreadLocalRandom.current().nextLong(MAX_JITTER.toMillis() + 1));
    }

    // 대기 중 중단 상태를 복원하고 추가 호출 없이 실패 전달
    private static void sleep(Duration duration) {
        try {
            TimeUnit.NANOSECONDS.sleep(duration.toNanos());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new KapePriceException(Reason.INTERRUPTED);
        }
    }
}
