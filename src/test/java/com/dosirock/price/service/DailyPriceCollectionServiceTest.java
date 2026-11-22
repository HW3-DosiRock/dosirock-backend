package com.dosirock.price.service;

import com.dosirock.external.at.AtPriceClient;
import com.dosirock.external.at.exception.AtPriceException;
import com.dosirock.external.kape.KapePriceClient;
import com.dosirock.external.kape.exception.KapePriceException;
import com.dosirock.price.domain.PriceSource;
import com.dosirock.price.repository.PriceHistoryRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 실제 수집 없이 출처별 독립 실행. 같은 날 재실행 생략, 앱 시작 시 수집, 결과와 실패 로그 검증
@ExtendWith(OutputCaptureExtension.class)
class DailyPriceCollectionServiceTest {

    // 2026-11-24 06:00 한국 시간
    private static final Instant NOW = Instant.parse("2026-11-23T21:00:00Z");

    private final AtPriceCollectionService atCollectionService = mock(AtPriceCollectionService.class);
    private final KapePriceCollectionService kapeCollectionService = mock(KapePriceCollectionService.class);
    private final AtPriceClient atClient = mock(AtPriceClient.class);
    private final KapePriceClient kapeClient = mock(KapePriceClient.class);
    private final PriceHistoryRepository historyRepository = mock(PriceHistoryRepository.class);
    private final Clock clock = mock(Clock.class);
    private final DailyPriceCollectionService service = new DailyPriceCollectionService(
            atCollectionService,
            kapeCollectionService,
            atClient,
            kapeClient,
            historyRepository,
            clock
    );

    // 두 출처 모두 성공하고 aT 1회, KAPE 24회 호출하는 기본 수집 준비
    @BeforeEach
    void 수집_결과와_요청_수_준비() {
        when(clock.instant()).thenReturn(NOW);
        when(atClient.requestCount()).thenReturn(10L, 11L);
        when(kapeClient.requestCount()).thenReturn(100L, 124L);
        when(atCollectionService.collect()).thenReturn(new AtPriceCollectionService.Result(28, 0, List.of()));
        when(kapeCollectionService.collect()).thenReturn(new KapePriceCollectionService.Result(15, 1, List.of("우유")));
    }

    // 다른 테스트에 영향을 주지 않는 중단 상태 정리
    @AfterEach
    void 중단_상태_정리() {
        Thread.interrupted();
    }

    // 출처별 생성, 갱신, 건너뛴 재료와 수집 전후 차이로 계산한 호출 횟수 기록
    @Test
    @DisplayName("두 출처 수집과 결과 로그")
    void 두_출처_수집과_결과_로그(CapturedOutput output) {
        service.collect();

        verify(atCollectionService).collect();
        verify(kapeCollectionService).collect();
        assertThat(output.getOut())
                .contains("AT 가격 수집 완료: 생성 28건, 갱신 0건, 건너뛴 재료 [], 호출 1회")
                .contains("KAPE 가격 수집 완료: 생성 15건, 갱신 1건, 건너뛴 재료 [우유], 호출 24회");
    }

    // aT가 재시도 후에도 실패하면 실패 원인과 호출 횟수를 남기고 KAPE는 그대로 수집
    @Test
    @DisplayName("한 출처 실패 시 다른 출처 수집 유지")
    void 한_출처_실패_시_다른_출처_수집_유지(CapturedOutput output) {
        when(atClient.requestCount()).thenReturn(10L, 13L);
        when(atCollectionService.collect()).thenThrow(new AtPriceException(AtPriceException.Reason.SERVER_ERROR));

        service.collect();

        verify(kapeCollectionService).collect();
        assertThat(output.getOut()).contains("AT 가격 수집 실패: SERVER_ERROR, 호출 3회");
    }

    // 같은 날 다시 실행하면 성공한 KAPE는 건너뛰고 실패한 aT만 다시 수집
    @Test
    @DisplayName("같은 날 재실행의 실패 출처만 수집")
    void 같은_날_재실행의_실패_출처만_수집() {
        when(atCollectionService.collect())
                .thenThrow(new AtPriceException(AtPriceException.Reason.TIMEOUT))
                .thenReturn(new AtPriceCollectionService.Result(28, 0, List.of()));

        service.collect();
        service.collect();
        service.collect();

        verify(atCollectionService, times(2)).collect();
        verify(kapeCollectionService, times(1)).collect();
    }

    // 날짜가 바뀌면 전날 성공한 출처도 다시 수집
    @Test
    @DisplayName("다음 날의 전체 출처 재수집")
    void 다음_날의_전체_출처_재수집() {
        service.collect();
        when(clock.instant()).thenReturn(NOW.plusSeconds(86_400));

        service.collect();

        verify(atCollectionService, times(2)).collect();
        verify(kapeCollectionService, times(2)).collect();
    }

    // 저장 실패처럼 외부 호출이 아닌 예외는 예외 종류만 남기고 메시지와 다음 출처 수집에 영향 없음
    @Test
    @DisplayName("예상하지 못한 실패의 예외 종류만 기록")
    void 예상하지_못한_실패의_예외_종류만_기록(CapturedOutput output) {
        when(atCollectionService.collect()).thenThrow(new IllegalStateException("serviceKey=secret-key"));

        service.collect();

        verify(kapeCollectionService).collect();
        assertThat(output.getAll())
                .contains("AT 가격 수집 실패: IllegalStateException, 호출 1회")
                .doesNotContain("secret-key");
    }

    // aT 수집이 중단되면 KAPE를 받지 않고 실패 원인을 남김
    @Test
    @DisplayName("중단 시 다음 출처 미수집")
    void 중단_시_다음_출처_미수집(CapturedOutput output) {
        when(atCollectionService.collect()).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            throw new AtPriceException(AtPriceException.Reason.INTERRUPTED);
        });

        service.collect();

        verify(kapeCollectionService, never()).collect();
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        assertThat(output.getOut()).contains("AT 가격 수집 실패: INTERRUPTED");
    }

    // KAPE의 실패 원인도 같은 형식으로 기록하고 같은 날 다시 수집 대상으로 남김
    @Test
    @DisplayName("KAPE 실패 원인 기록과 재실행 대상 유지")
    void KAPE_실패_원인_기록과_재실행_대상_유지(CapturedOutput output) {
        when(kapeCollectionService.collect()).thenThrow(new KapePriceException(KapePriceException.Reason.INTERRUPTED));

        service.collect();
        service.collect();

        assertThat(output.getOut()).contains("KAPE 가격 수집 실패: INTERRUPTED");
        verify(kapeCollectionService, times(2)).collect();
        verify(atCollectionService, times(1)).collect();
    }

    // 앱 시작 시 이력이 없는 KAPE만 수집하고 이력이 있는 aT는 호출하지 않음
    @Test
    @DisplayName("앱 시작 시 이력이 없는 출처만 수집")
    void 앱_시작_시_이력이_없는_출처만_수집(CapturedOutput output) {
        when(historyRepository.existsByMappingSource(PriceSource.AT)).thenReturn(true);

        service.collectWithoutHistory();

        verify(atCollectionService, never()).collect();
        verify(kapeCollectionService).collect();
        assertThat(output.getOut()).contains("KAPE 가격 수집 완료");
    }

    // 두 출처 모두 이력이 있으면 앱 시작 시 수집하지 않음
    @Test
    @DisplayName("이력이 있으면 앱 시작 시 수집 생략")
    void 이력이_있으면_앱_시작_시_수집_생략() {
        when(historyRepository.existsByMappingSource(PriceSource.AT)).thenReturn(true);
        when(historyRepository.existsByMappingSource(PriceSource.KAPE)).thenReturn(true);

        service.collectWithoutHistory();

        verify(atCollectionService, never()).collect();
        verify(kapeCollectionService, never()).collect();
    }

    // 앱 시작 시 수집이 성공해도 성공일을 남기지 않아 같은 날 06:00 예약 수집은 실행
    @Test
    @DisplayName("앱 시작 시 수집 후 같은 날 예약 수집 유지")
    void 앱_시작_시_수집_후_같은_날_예약_수집_유지() {
        service.collectWithoutHistory();

        service.collect();

        verify(atCollectionService, times(2)).collect();
        verify(kapeCollectionService, times(2)).collect();
    }

    // 자동 실행을 끈 테스트 설정에서는 예약 실행과 앱 시작 시 수집의 Bean을 만들지 않는 조건 확인
    @Test
    @DisplayName("자동 실행 설정의 Bean 생성 조건")
    void 자동_실행_설정의_Bean_생성_조건() {
        ConditionalOnProperty condition = DailyPriceCollectionService.class.getAnnotation(ConditionalOnProperty.class);

        assertThat(condition.name()).containsExactly("app.scheduling.enabled");
        assertThat(condition.havingValue()).isEqualTo("true");
        assertThat(condition.matchIfMissing()).isTrue();
    }

    // 설정한 cron과 시간대로 계산한 실행 시각이 한국 시간 06시부터 09시까지 매시 정각이고 다음 날 06시로 이어지는지 확인
    @Test
    @DisplayName("예약 실행 시각 설정")
    void 예약_실행_시각_설정() throws NoSuchMethodException {
        Scheduled scheduled = DailyPriceCollectionService.class.getMethod("collect").getAnnotation(Scheduled.class);
        CronExpression cron = CronExpression.parse(scheduled.cron());
        ZonedDateTime time = ZonedDateTime.of(2026, 11, 24, 5, 59, 59, 0, ZoneId.of(scheduled.zone()));

        List<ZonedDateTime> executions = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            time = cron.next(time);
            executions.add(time);
        }

        assertThat(scheduled.zone()).isEqualTo("Asia/Seoul");
        assertThat(executions).extracting(ZonedDateTime::toLocalDateTime).containsExactly(
                LocalDateTime.of(2026, 11, 24, 6, 0),
                LocalDateTime.of(2026, 11, 24, 7, 0),
                LocalDateTime.of(2026, 11, 24, 8, 0),
                LocalDateTime.of(2026, 11, 24, 9, 0),
                LocalDateTime.of(2026, 11, 25, 6, 0)
        );
    }
}
