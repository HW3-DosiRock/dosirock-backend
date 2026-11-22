package com.dosirock.external.at.service;

import com.dosirock.external.at.AtPriceClient;
import com.dosirock.external.at.dto.AtPriceItem;
import com.dosirock.external.at.dto.AtPricePage;
import com.dosirock.external.at.exception.AtPriceException;
import com.dosirock.external.at.exception.AtPriceException.Reason;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

// aT 소매가격 전체 페이지 수신과 페이지별 일시적 오류 재시도
@Service
public class AtPriceFetchService {

    // 최초 1회와 추가 2회를 합산한 페이지별 호출 상한
    private static final int MAX_ATTEMPTS = 3;
    // 첫 번째와 두 번째 추가 호출 전 기본 대기
    private static final List<Duration> RETRY_WAITS = List.of(Duration.ofSeconds(1), Duration.ofSeconds(2));
    // 기본 대기에 더하는 무작위 지연의 상한
    private static final Duration MAX_JITTER = Duration.ofMillis(500);

    // 재시도 없이 페이지를 1회만 호출하는 외부 통신
    private final AtPriceClient client;
    // 재시도 대기, 테스트에서는 실제 대기 없이 기록
    private final Consumer<Duration> sleeper;
    // 기본 대기에 더할 무작위 지연, 테스트에서는 고정값으로 교체
    private final Supplier<Duration> jitter;

    // 생성자: 운영용 중단 가능한 대기 함수와 무작위 지연 연결
    @Autowired
    public AtPriceFetchService(AtPriceClient client) {
        this(client, AtPriceFetchService::sleep, AtPriceFetchService::randomJitter);
    }

    // 생성자: 재시도 경계 테스트용 대기 함수와 지연 전달
    AtPriceFetchService(AtPriceClient client, Consumer<Duration> sleeper, Supplier<Duration> jitter) {
        this.client = client;
        this.sleeper = sleeper;
        this.jitter = jitter;
    }

    // 전체 페이지를 받은 뒤 행 목록 반환, 한 페이지라도 최종 실패하면 전체 실패
    public List<AtPriceItem> fetchAll() {
        AtPricePage first = fetchWithRetry(1);
        int totalCount = first.totalCount();
        // Java 17에는 Math.ceilDiv가 없어 올림 나눗셈으로 전체 페이지 수 계산
        int pageCount = (totalCount + AtPriceClient.PAGE_SIZE - 1) / AtPriceClient.PAGE_SIZE;

        List<AtPriceItem> items = new ArrayList<>(first.items());
        for (int pageNo = 2; pageNo <= pageCount; pageNo++) {
            AtPricePage page = fetchWithRetry(pageNo);
            // 페이지를 나눠 받는 사이에 자료가 바뀌면 행이 빠지거나 겹칠 수 있어 같은 전체 건수만 허용
            if (page.totalCount() != totalCount) {
                throw new AtPriceException(Reason.INVALID_RESPONSE);
            }
            items.addAll(page.items());
        }
        // 합친 행 수가 전체 건수와 다르면 일부만 받은 것으로 보고 거부
        if (items.size() != totalCount) {
            throw new AtPriceException(Reason.INVALID_RESPONSE);
        }
        return List.copyOf(items);
    }

    // 한 페이지의 호출과 재시도, 재시도 횟수는 페이지마다 따로 계산
    private AtPricePage fetchWithRetry(int pageNo) {
        int attempts = 0;
        while (true) {
            attempts++;
            if (Thread.currentThread().isInterrupted()) {
                throw new AtPriceException(Reason.INTERRUPTED);
            }
            try {
                return client.fetchPage(pageNo);
            } catch (AtPriceException exception) {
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
            throw new AtPriceException(Reason.INTERRUPTED);
        }
    }
}
