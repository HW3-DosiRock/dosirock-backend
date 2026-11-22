package com.dosirock.external.kape.service;

import com.dosirock.external.kape.KapePriceClient;
import com.dosirock.external.kape.dto.KapePriceItem;
import com.dosirock.external.kape.exception.KapePriceException;
import com.dosirock.external.kape.exception.KapePriceException.Reason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 실제 대기 없이 KAPE 요청별 재시도와 중단 처리 검증
class KapePriceFetchServiceTest {

    // 무작위 지연 대신 사용할 고정 지연
    private static final Duration JITTER = Duration.ofMillis(100);
    private static final LocalDate DATE = LocalDate.of(2026, 11, 3);
    private static final KapePriceItem MILK = new KapePriceItem(
            "20261103",
            "9908",
            "01",
            "흰우유",
            "구분없음",
            "원/1L",
            "2987"
    );

    private final KapePriceClient client = mock(KapePriceClient.class);
    private final List<Duration> waits = new ArrayList<>();
    private final KapePriceFetchService service = new KapePriceFetchService(client, waits::add, () -> JITTER);

    // 다른 테스트에 영향을 주지 않는 중단 상태 정리
    @AfterEach
    void 중단_상태_정리() {
        Thread.interrupted();
    }

    // 요청 날짜와 코드를 그대로 전달하고 대기 없이 1회 호출
    @Test
    @DisplayName("정상 응답의 단일 호출과 행 반환")
    void 정상_응답의_단일_호출과_행_반환() {
        when(client.fetch(DATE, "9908", "01")).thenReturn(List.of(MILK));

        assertThat(service.fetch(DATE, "9908", "01")).containsExactly(MILK);
        verify(client, times(1)).fetch(any(), anyString(), anyString());
        assertThat(waits).isEmpty();
    }

    // 결과가 없는 정상 응답은 실패가 아니므로 재시도 없이 빈 목록 반환
    @Test
    @DisplayName("결과 없는 응답의 빈 목록")
    void 결과_없는_응답의_빈_목록() {
        when(client.fetch(DATE, "9908", "01")).thenReturn(List.of());

        assertThat(service.fetch(DATE, "9908", "01")).isEmpty();
        verify(client, times(1)).fetch(any(), anyString(), anyString());
        assertThat(waits).isEmpty();
    }

    // 재시도 가능한 실패 후 세 번째 호출의 성공과 단계별 대기 확인
    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"TIMEOUT", "SERVER_ERROR", "NETWORK_ERROR"})
    @DisplayName("재시도 가능한 실패의 세 번째 성공")
    void 재시도_가능한_실패의_세_번째_성공(Reason reason) {
        when(client.fetch(DATE, "9908", "01"))
                .thenThrow(new KapePriceException(reason))
                .thenThrow(new KapePriceException(reason))
                .thenReturn(List.of(MILK));

        assertThat(service.fetch(DATE, "9908", "01")).containsExactly(MILK);
        verify(client, times(3)).fetch(DATE, "9908", "01");
        assertThat(waits).containsExactly(Duration.ofMillis(1100), Duration.ofMillis(2100));
    }

    // 재시도 가능한 실패가 계속되면 최초 포함 3회 호출 후 같은 원인으로 실패
    @Test
    @DisplayName("재시도 가능한 실패의 최대 시도 후 실패")
    void 재시도_가능한_실패의_최대_시도_후_실패() {
        when(client.fetch(DATE, "9908", "01")).thenThrow(new KapePriceException(Reason.SERVER_ERROR));

        KapePriceException exception = 실패(service);

        assertThat(exception.getReason()).isEqualTo(Reason.SERVER_ERROR);
        verify(client, times(3)).fetch(DATE, "9908", "01");
        assertThat(waits).hasSize(2);
    }

    // 재시도 불가 실패의 단일 호출과 같은 예외 전달 확인
    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"CONFIGURATION", "AUTHENTICATION", "BAD_REQUEST", "INVALID_RESPONSE"})
    @DisplayName("재시도 불가 실패의 단일 호출")
    void 재시도_불가_실패의_단일_호출(Reason reason) {
        KapePriceException failure = new KapePriceException(reason);
        when(client.fetch(DATE, "9908", "01")).thenThrow(failure);

        KapePriceException exception = 실패(service);

        assertThat(exception).isSameAs(failure);
        verify(client, times(1)).fetch(any(), anyString(), anyString());
        assertThat(waits).isEmpty();
    }

    // 앞 요청의 재시도가 다음 요청의 재시도 기회를 줄이지 않는지 확인
    @Test
    @DisplayName("요청별 독립 재시도 횟수")
    void 요청별_독립_재시도_횟수() {
        LocalDate previous = DATE.minusDays(1);
        when(client.fetch(DATE, "9908", "01"))
                .thenThrow(new KapePriceException(Reason.TIMEOUT))
                .thenReturn(List.of());
        when(client.fetch(previous, "9908", "01"))
                .thenThrow(new KapePriceException(Reason.NETWORK_ERROR))
                .thenThrow(new KapePriceException(Reason.SERVER_ERROR))
                .thenReturn(List.of(MILK));

        assertThat(service.fetch(DATE, "9908", "01")).isEmpty();
        assertThat(service.fetch(previous, "9908", "01")).containsExactly(MILK);
        verify(client, times(2)).fetch(DATE, "9908", "01");
        verify(client, times(3)).fetch(previous, "9908", "01");
        assertThat(waits).containsExactly(
                Duration.ofMillis(1100),
                Duration.ofMillis(1100),
                Duration.ofMillis(2100)
        );
    }

    // 중단 실패의 추가 호출 방지와 중단 상태 복원, 시작 전 중단 시 호출 생략 확인
    @Test
    @DisplayName("중단 실패의 추가 호출 방지와 중단 상태 복원")
    void 중단_실패의_추가_호출_방지와_중단_상태_복원() {
        when(client.fetch(DATE, "9908", "01")).thenThrow(new KapePriceException(Reason.INTERRUPTED));

        assertThat(실패(service).getReason()).isEqualTo(Reason.INTERRUPTED);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        verify(client, times(1)).fetch(DATE, "9908", "01");

        assertThat(실패(service).getReason()).isEqualTo(Reason.INTERRUPTED);
        verify(client, times(1)).fetch(DATE, "9908", "01");
    }

    // 운영 생성자의 재시도 대기 중 중단되면 추가 호출 없이 중단 실패와 중단 상태 복원
    @Test
    @DisplayName("재시도 대기 중 중단의 추가 호출 방지")
    void 재시도_대기_중_중단의_추가_호출_방지() {
        KapePriceFetchService operating = new KapePriceFetchService(client);
        when(client.fetch(DATE, "9908", "01")).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            throw new KapePriceException(Reason.TIMEOUT);
        });

        assertThat(실패(operating).getReason()).isEqualTo(Reason.INTERRUPTED);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        verify(client, times(1)).fetch(DATE, "9908", "01");
    }

    // 운영 무작위 지연이 0 이상 0.5초 이하의 범위인지 확인
    @Test
    @DisplayName("운영 무작위 지연의 범위")
    void 운영_무작위_지연의_범위() {
        for (int i = 0; i < 1000; i++) {
            assertThat(KapePriceFetchService.randomJitter())
                    .isBetween(Duration.ZERO, Duration.ofMillis(500));
        }
    }

    // 기본 요청의 실패 예외 반환
    private KapePriceException 실패(KapePriceFetchService target) {
        return catchThrowableOfType(KapePriceException.class, () -> target.fetch(DATE, "9908", "01"));
    }
}
