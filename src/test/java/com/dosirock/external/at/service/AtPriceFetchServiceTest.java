package com.dosirock.external.at.service;

import com.dosirock.external.at.AtPriceClient;
import com.dosirock.external.at.dto.AtPriceItem;
import com.dosirock.external.at.dto.AtPricePage;
import com.dosirock.external.at.exception.AtPriceException;
import com.dosirock.external.at.exception.AtPriceException.Reason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 실제 대기 없이 aT 전체 페이지 수신과 페이지별 재시도, 일관성 확인 및 중단 처리 검증
class AtPriceFetchServiceTest {

    // 무작위 지연 대신 사용할 고정 지연
    private static final Duration JITTER = Duration.ofMillis(100);

    private final AtPriceClient client = mock(AtPriceClient.class);
    private final List<Duration> waits = new ArrayList<>();
    private final AtPriceFetchService service = new AtPriceFetchService(client, waits::add, () -> JITTER);

    // 다른 테스트에 영향을 주지 않는 중단 상태 정리
    @AfterEach
    void 중단_상태_정리() {
        Thread.interrupted();
    }

    // 전체 건수가 한 페이지 이하이면 1페이지만 호출하고 대기 없이 행 반환
    @Test
    @DisplayName("한 페이지 응답의 단일 호출과 행 반환")
    void 한_페이지_응답의_단일_호출과_행_반환() {
        when(client.fetchPage(1)).thenReturn(페이지(3, 0, 3));

        List<AtPriceItem> items = service.fetchAll();

        assertThat(items).extracting(AtPriceItem::itemCode).containsExactly("0", "1", "2");
        verify(client, times(1)).fetchPage(anyInt());
        assertThat(waits).isEmpty();
    }

    // 1,000건을 넘는 전체 건수의 페이지 수 계산과 페이지 순서의 행 합산
    @Test
    @DisplayName("여러 페이지의 순서대로 수신과 행 합산")
    void 여러_페이지의_순서대로_수신과_행_합산() {
        when(client.fetchPage(1)).thenReturn(페이지(2001, 0, 1000));
        when(client.fetchPage(2)).thenReturn(페이지(2001, 1000, 1000));
        when(client.fetchPage(3)).thenReturn(페이지(2001, 2000, 1));

        List<AtPriceItem> items = service.fetchAll();

        assertThat(items).hasSize(2001);
        assertThat(items).extracting(AtPriceItem::itemCode)
                .containsExactlyElementsOf(IntStream.range(0, 2001).mapToObj(String::valueOf).toList());
        var order = inOrder(client);
        order.verify(client).fetchPage(1);
        order.verify(client).fetchPage(2);
        order.verify(client).fetchPage(3);
        verify(client, times(3)).fetchPage(anyInt());
    }

    // 결과가 없으면 1페이지만 호출하고 빈 목록 반환
    @Test
    @DisplayName("결과 없는 응답의 빈 목록")
    void 결과_없는_응답의_빈_목록() {
        when(client.fetchPage(1)).thenReturn(new AtPricePage(0, List.of()));

        assertThat(service.fetchAll()).isEmpty();
        verify(client, times(1)).fetchPage(anyInt());
    }

    // 재시도 가능한 실패 후 세 번째 호출의 성공과 단계별 대기 확인
    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"TIMEOUT", "SERVER_ERROR", "NETWORK_ERROR"})
    @DisplayName("재시도 가능한 실패의 세 번째 성공")
    void 재시도_가능한_실패의_세_번째_성공(Reason reason) {
        when(client.fetchPage(1))
                .thenThrow(new AtPriceException(reason))
                .thenThrow(new AtPriceException(reason))
                .thenReturn(페이지(1, 0, 1));

        assertThat(service.fetchAll()).hasSize(1);
        verify(client, times(3)).fetchPage(1);
        assertThat(waits).containsExactly(Duration.ofMillis(1100), Duration.ofMillis(2100));
    }

    // 재시도 가능한 실패가 계속되면 최초 포함 3회 호출 후 같은 원인으로 실패
    @Test
    @DisplayName("재시도 가능한 실패의 최대 시도 후 실패")
    void 재시도_가능한_실패의_최대_시도_후_실패() {
        when(client.fetchPage(1)).thenThrow(new AtPriceException(Reason.SERVER_ERROR));

        AtPriceException exception = catchThrowableOfType(AtPriceException.class, service::fetchAll);

        assertThat(exception.getReason()).isEqualTo(Reason.SERVER_ERROR);
        verify(client, times(3)).fetchPage(1);
        assertThat(waits).hasSize(2);
    }

    // 재시도 불가 실패의 단일 호출과 같은 예외 전달 확인
    @ParameterizedTest
    @EnumSource(value = Reason.class, names = {"CONFIGURATION", "AUTHENTICATION", "BAD_REQUEST", "INVALID_RESPONSE"})
    @DisplayName("재시도 불가 실패의 단일 호출")
    void 재시도_불가_실패의_단일_호출(Reason reason) {
        AtPriceException failure = new AtPriceException(reason);
        when(client.fetchPage(1)).thenThrow(failure);

        AtPriceException exception = catchThrowableOfType(AtPriceException.class, service::fetchAll);

        assertThat(exception).isSameAs(failure);
        verify(client, times(1)).fetchPage(anyInt());
        assertThat(waits).isEmpty();
    }

    // 앞 페이지의 재시도가 다음 페이지의 재시도 기회를 줄이지 않는지 확인
    @Test
    @DisplayName("페이지별 독립 재시도 횟수")
    void 페이지별_독립_재시도_횟수() {
        when(client.fetchPage(1))
                .thenThrow(new AtPriceException(Reason.TIMEOUT))
                .thenReturn(페이지(1001, 0, 1000));
        when(client.fetchPage(2))
                .thenThrow(new AtPriceException(Reason.NETWORK_ERROR))
                .thenThrow(new AtPriceException(Reason.SERVER_ERROR))
                .thenReturn(페이지(1001, 1000, 1));

        assertThat(service.fetchAll()).hasSize(1001);
        verify(client, times(2)).fetchPage(1);
        verify(client, times(3)).fetchPage(2);
        assertThat(waits).containsExactly(
                Duration.ofMillis(1100),
                Duration.ofMillis(1100),
                Duration.ofMillis(2100)
        );
    }

    // 중간 페이지가 최종 실패하면 앞선 페이지 결과 없이 실패하고 다음 페이지를 호출하지 않음
    @Test
    @DisplayName("중간 페이지 실패의 전체 실패")
    void 중간_페이지_실패의_전체_실패() {
        when(client.fetchPage(1)).thenReturn(페이지(2001, 0, 1000));
        when(client.fetchPage(2)).thenThrow(new AtPriceException(Reason.AUTHENTICATION));

        AtPriceException exception = catchThrowableOfType(AtPriceException.class, service::fetchAll);

        assertThat(exception.getReason()).isEqualTo(Reason.AUTHENTICATION);
        verify(client, never()).fetchPage(3);
    }

    // 페이지 사이에 전체 건수가 바뀌거나 받은 행 수가 전체 건수와 다르면 일부 자료로 보고 거부
    @Test
    @DisplayName("페이지 간 전체 건수 변경과 행 수 불일치의 거부")
    void 페이지_간_전체_건수_변경과_행_수_불일치의_거부() {
        when(client.fetchPage(1)).thenReturn(페이지(1001, 0, 1000));
        when(client.fetchPage(2)).thenReturn(페이지(1002, 1000, 2));

        assertThat(catchThrowableOfType(AtPriceException.class, service::fetchAll).getReason())
                .isEqualTo(Reason.INVALID_RESPONSE);

        when(client.fetchPage(1)).thenReturn(페이지(3, 0, 2));

        assertThat(catchThrowableOfType(AtPriceException.class, service::fetchAll).getReason())
                .isEqualTo(Reason.INVALID_RESPONSE);
    }

    // 중단 실패의 추가 호출 방지와 중단 상태 복원, 시작 전 중단 시 호출 생략 확인
    @Test
    @DisplayName("중단 실패의 추가 호출 방지와 중단 상태 복원")
    void 중단_실패의_추가_호출_방지와_중단_상태_복원() {
        when(client.fetchPage(1)).thenThrow(new AtPriceException(Reason.INTERRUPTED));

        assertThat(catchThrowableOfType(AtPriceException.class, service::fetchAll).getReason())
                .isEqualTo(Reason.INTERRUPTED);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        verify(client, times(1)).fetchPage(1);

        assertThat(catchThrowableOfType(AtPriceException.class, service::fetchAll).getReason())
                .isEqualTo(Reason.INTERRUPTED);
        verify(client, times(1)).fetchPage(1);
    }

    // 운영 생성자의 재시도 대기 중 중단되면 추가 호출 없이 중단 실패와 중단 상태 복원
    @Test
    @DisplayName("재시도 대기 중 중단의 추가 호출 방지")
    void 재시도_대기_중_중단의_추가_호출_방지() {
        AtPriceFetchService operating = new AtPriceFetchService(client);
        when(client.fetchPage(1)).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            throw new AtPriceException(Reason.TIMEOUT);
        });

        assertThat(catchThrowableOfType(AtPriceException.class, operating::fetchAll).getReason())
                .isEqualTo(Reason.INTERRUPTED);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
        verify(client, times(1)).fetchPage(1);
    }

    // 운영 무작위 지연이 0 이상 0.5초 이하의 범위인지 확인
    @Test
    @DisplayName("운영 무작위 지연의 범위")
    void 운영_무작위_지연의_범위() {
        for (int i = 0; i < 1000; i++) {
            assertThat(AtPriceFetchService.randomJitter())
                    .isBetween(Duration.ZERO, Duration.ofMillis(500));
        }
    }

    // 전체 건수와 시작 순번부터 지정한 수의 행을 담은 페이지 생성, 품목 코드에 순번 기록
    private AtPricePage 페이지(int totalCount, int start, int size) {
        List<AtPriceItem> items = IntStream.range(start, start + size)
                .mapToObj(index -> new AtPriceItem("20261103", "01", "200", String.valueOf(index), "품목",
                        "00", "품종", "04", "상품", "kg", "1", "1000", null))
                .toList();
        return new AtPricePage(totalCount, items);
    }
}
