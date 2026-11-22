package com.dosirock.external.at;

import com.dosirock.external.at.config.AtPriceConfig;
import com.dosirock.external.at.config.AtPriceProperties;
import com.dosirock.external.at.dto.AtPriceItem;
import com.dosirock.external.at.dto.AtPricePage;
import com.dosirock.external.at.exception.AtPriceException;
import com.dosirock.external.at.exception.AtPriceException.Reason;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

// 로컬 HTTP 서버를 이용한 aT 단일 페이지 호출과 오류 구분 및 요청별 제한시간 검증
class AtPriceClientTest {

    // 인코딩이 필요한 +, /, =와 앞뒤 공백을 포함한 테스트 인증키
    private static final String SERVICE_KEY = " local+test/key= ";
    private static final String TRIMMED_KEY = "local+test/key=";
    // 실제 응답 형식을 따른 행: 가격과 규격은 문자열, 지난주 가격은 null 가능
    private static final String SUCCESS = """
            {"response":{"header":{"resultCode":"0","resultMsg":"정상"},
            "body":{"dataType":"JSON","items":{"item":[
            {"exmn_ymd":"20261103","se_cd":"01","se_nm":"소매","ctgry_cd":"200","item_cd":"245","item_nm":"양파",
            "vrty_cd":"00","vrty_nm":"양파","grd_cd":"04","grd_nm":"상품","unit":"kg","unit_sz":"1",
            "exmn_dd_prc":"3580","ww1_bfr_prc":"3620","exmn_dd_cnvs_prc":"3580"},
            {"exmn_ymd":"20261103","se_cd":"01","ctgry_cd":"200","item_cd":"211","item_nm":"배추",
            "vrty_cd":"03","vrty_nm":"가을","grd_cd":"04","grd_nm":"상품","unit":"포기","unit_sz":"1",
            "exmn_dd_prc":"4510","ww1_bfr_prc":null},
            {"exmn_ymd":"20261103","se_cd":"01","ctgry_cd":"600","item_cd":"638","item_nm":"마른멸치",
            "vrty_cd":"00","vrty_nm":"마른멸치","grd_cd":"27","grd_nm":"대멸","unit":"g","unit_sz":"100",
            "exmn_dd_prc":"2650"}
            ]},"numOfRows":1000,"pageNo":1,"totalCount":3}}}
            """;

    private final AtomicInteger requestCount = new AtomicInteger();
    private final BlockingQueue<String> rawQueries = new LinkedBlockingQueue<>();

    private HttpServer server;
    private ExecutorService serverExecutor;
    private String priceUrl;
    private AtPriceClient client;
    private volatile HttpHandler handler;

    // 실제 API와 분리한 임의 포트 서버와 응답 2초 제한의 호출 객체 준비
    @BeforeEach
    void 호출_환경_준비() throws IOException {
        serverExecutor = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(serverExecutor);
        handler = exchange -> 응답(exchange, 200, SUCCESS);
        server.createContext("/price", exchange -> {
            requestCount.incrementAndGet();
            rawQueries.add(exchange.getRequestURI().getRawQuery());
            handler.handle(exchange);
        });
        server.start();
        priceUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/price";
        client = 호출_객체(priceUrl, SERVICE_KEY, Duration.ofSeconds(2));
    }

    // 시간 초과 후 남은 서버 처리와 실행 스레드 정리
    @AfterEach
    void 호출_환경_정리() {
        server.stop(0);
        serverExecutor.shutdownNow();
    }

    // Spring Boot Builder를 사용한 자동 구성과 인증키 없는 설정의 앱 시작 및 호출 전 거부 확인
    @Test
    @DisplayName("인증키 없는 aT 설정의 앱 시작과 호출 거부")
    void 인증키_없는_aT_설정의_앱_시작과_호출_거부() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        JacksonAutoConfiguration.class,
                        HttpMessageConvertersAutoConfiguration.class,
                        RestClientAutoConfiguration.class
                ))
                .withUserConfiguration(AtPriceTestConfig.class)
                .withPropertyValues("external.at.price-url=" + priceUrl, "external.at.service-key=")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AtPriceClient.class);
                    assertThat(context.getBean(AtPriceProperties.class).serviceKey()).isEmpty();
                    AtPriceException exception = catchThrowableOfType(AtPriceException.class,
                            () -> context.getBean(AtPriceClient.class).fetchPage(1));
                    assertThat(exception.getReason()).isEqualTo(Reason.CONFIGURATION);
                    assertThat(exception.isRetryable()).isFalse();
                    assertThat(context.getBean(AtPriceClient.class).requestCount()).isZero();
                });
        assertThat(requestCount).hasValue(0);
    }

    // 소매 조건과 페이지 크기 및 인증키가 공백 제거 후 한 번만 인코딩되어 전달되는지 확인
    @Test
    @DisplayName("요청 파라미터와 인증키의 1회 인코딩")
    void 요청_파라미터와_인증키의_1회_인코딩() throws InterruptedException {
        client.fetchPage(2);

        String rawQuery = rawQueries.poll(5, TimeUnit.SECONDS);
        assertThat(rawQuery).contains(
                "serviceKey=local%2Btest%2Fkey%3D",
                "pageNo=2",
                "numOfRows=1000",
                "returnType=JSON"
        );
        assertThat(rawQuery).doesNotContain("%25", "+", " ");
        assertThat(URLDecoder.decode(rawQuery, StandardCharsets.UTF_8))
                .contains("serviceKey=" + TRIMMED_KEY, "cond[se_cd::EQ]=01");
        assertThat(requestCount).hasValue(1);
    }

    // 전체 건수와 행의 원문 값, 코드의 선행 0과 지난주 가격 null 및 미제공 필드 유지 확인
    @Test
    @DisplayName("정상 응답의 전체 건수와 행 원문 유지")
    void 정상_응답의_전체_건수와_행_원문_유지() {
        AtPricePage page = client.fetchPage(1);

        assertThat(page.totalCount()).isEqualTo(3);
        assertThat(page.items()).containsExactly(
                new AtPriceItem(
                        "20261103",
                        "01",
                        "200",
                        "245",
                        "양파",
                        "00",
                        "양파",
                        "04",
                        "상품",
                        "kg",
                        "1",
                        "3580",
                        "3620"
                ),
                new AtPriceItem(
                        "20261103",
                        "01",
                        "200",
                        "211",
                        "배추",
                        "03",
                        "가을",
                        "04",
                        "상품",
                        "포기",
                        "1",
                        "4510",
                        null
                ),
                new AtPriceItem(
                        "20261103",
                        "01",
                        "600",
                        "638",
                        "마른멸치",
                        "00",
                        "마른멸치",
                        "27",
                        "대멸",
                        "g",
                        "100",
                        "2650",
                        null
                )
        );
        assertThatThrownBy(() -> page.items().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    // 결과가 없을 때 items나 item이 비어 와도 빈 목록으로 처리하는지 확인
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"response\":{\"header\":{\"resultCode\":\"0\"},\"body\":{\"items\":\"\",\"totalCount\":0}}}",
            "{\"response\":{\"header\":{\"resultCode\":\"0\"},\"body\":{\"items\":{\"item\":[]},\"totalCount\":0}}}",
            "{\"response\":{\"header\":{\"resultCode\":\"0\"},\"body\":{\"totalCount\":0}}}"
    })
    @DisplayName("결과 없는 응답의 빈 목록")
    void 결과_없는_응답의_빈_목록(String body) {
        handler = exchange -> 응답(exchange, 200, body);

        AtPricePage page = client.fetchPage(1);

        assertThat(page.totalCount()).isZero();
        assertThat(page.items()).isEmpty();
    }

    // 정상 코드가 아니거나 형식을 확인할 수 없는 응답은 재시도하지 않는 응답 오류로 처리하는지 확인
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"response\":{\"header\":{\"resultCode\":\"99\",\"resultMsg\":\"error\"}}}",
            "{\"response\":{\"body\":{\"totalCount\":0}}}",
            "{\"response\":{\"header\":{\"resultCode\":\"0\"},\"body\":{\"totalCount\":\"3\"}}}",
            "{\"response\":{\"header\":{\"resultCode\":\"0\"},\"body\":{\"totalCount\":-1}}}",
            "{\"response\":{\"header\":{\"resultCode\":\"0\"},\"body\":{}}}",
            "<OpenAPI_ServiceResponse><cmmMsgHeader>error</cmmMsgHeader></OpenAPI_ServiceResponse>",
            ""
    })
    @DisplayName("정상 코드가 아니거나 해석할 수 없는 응답의 거부")
    void 정상_코드가_아니거나_해석할_수_없는_응답의_거부(String body) {
        handler = exchange -> 응답(exchange, 200, body);

        AtPriceException exception = 실패();

        assertThat(exception.getReason()).isEqualTo(Reason.INVALID_RESPONSE);
        assertThat(exception.isRetryable()).isFalse();
        assertThat(exception.getCause()).isNull();
    }

    // HTTP 상태별 실패 구분과 Client 내부 재요청 없음, 예외에 인증키와 응답 원문 미포함 확인
    @ParameterizedTest
    @CsvSource({
            "400, BAD_REQUEST, false",
            "401, AUTHENTICATION, false",
            "403, AUTHENTICATION, false",
            "404, BAD_REQUEST, false",
            "429, BAD_REQUEST, false",
            "500, SERVER_ERROR, true",
            "502, SERVER_ERROR, true",
            "503, SERVER_ERROR, true"
    })
    @DisplayName("HTTP 상태별 실패 구분과 단일 호출 유지")
    void HTTP_상태별_실패_구분과_단일_호출_유지(int status, Reason reason, boolean retryable) {
        handler = exchange -> 응답(exchange, status, "upstream failure " + TRIMMED_KEY);

        AtPriceException exception = 실패();

        assertThat(exception.getReason()).isEqualTo(reason);
        assertThat(exception.isRetryable()).isEqualTo(retryable);
        assertThat(exception.getMessage()).doesNotContain(TRIMMED_KEY, "upstream failure");
        assertThat(exception.getCause()).isNull();
        assertThat(requestCount).hasValue(1);
        assertThat(client.requestCount()).isEqualTo(1);
    }

    // 응답 제한시간을 넘으면 재시도 가능한 시간 초과로 구분하고 Client가 다시 요청하지 않는지 확인
    @Test
    @DisplayName("응답 시간 초과의 구분과 단일 호출 유지")
    void 응답_시간_초과의_구분과_단일_호출_유지() {
        CountDownLatch release = new CountDownLatch(1);
        handler = exchange -> {
            대기(release);
            응답(exchange, 200, SUCCESS);
        };
        AtPriceClient shortTimeout = 호출_객체(priceUrl, SERVICE_KEY, Duration.ofMillis(300));

        try {
            AtPriceException exception = catchThrowableOfType(AtPriceException.class,
                    () -> shortTimeout.fetchPage(1));

            assertThat(exception.getReason()).isEqualTo(Reason.TIMEOUT);
            assertThat(exception.isRetryable()).isTrue();
            assertThat(exception.getMessage()).doesNotContain(TRIMMED_KEY);
            assertThat(exception.getCause()).isNull();
            assertThat(requestCount).hasValue(1);
            assertThat(shortTimeout.requestCount()).isEqualTo(1);
        } finally {
            release.countDown();
        }
    }

    // 응답 없이 연결이 끊기면 재시도 가능한 연결 오류로 구분하는지 확인
    // 닫힌 포트의 연결 거부는 운영체제마다 거부 시점이 달라 시간 초과와 섞이므로 수락 후 바로 닫는 서버 사용
    @Test
    @DisplayName("응답 전 연결 종료의 연결 오류 구분")
    void 응답_전_연결_종료의_연결_오류_구분() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            serverExecutor.submit(() -> {
                while (!socket.isClosed()) {
                    try (Socket accepted = socket.accept()) {
                        accepted.setSoLinger(true, 0);
                    } catch (IOException exception) {
                        return;
                    }
                }
            });
            AtPriceClient closing = 호출_객체(
                    "http://127.0.0.1:" + socket.getLocalPort() + "/price", SERVICE_KEY, Duration.ofSeconds(2));

            AtPriceException exception = catchThrowableOfType(AtPriceException.class,
                    () -> closing.fetchPage(1));

            assertThat(exception.getReason()).isEqualTo(Reason.NETWORK_ERROR);
            assertThat(exception.isRetryable()).isTrue();
            assertThat(exception.getMessage())
                    .doesNotContain(TRIMMED_KEY, String.valueOf(socket.getLocalPort()));
            assertThat(exception.getCause()).isNull();
            assertThat(closing.requestCount()).isEqualTo(1);
        }
    }

    // 보관한 실제 응답 원문 139행을 해석한 결과가 저장 테스트의 행 자료와 모두 같은지 확인
    @Test
    @DisplayName("실제 응답 원문의 전체 행 해석")
    void 실제_응답_원문의_전체_행_해석() throws IOException {
        String body = 자료("/price/at-recent-price-20261103.json");
        List<AtPriceItem> expected = JsonMapper.builder().build().readValue(
                자료("/price/at-price-items-20261103.json"),
                new TypeReference<List<AtPriceItem>>() {
                }
        );
        handler = exchange -> 응답(exchange, 200, body);

        AtPricePage page = client.fetchPage(1);

        assertThat(page.totalCount()).isEqualTo(139);
        assertThat(page.items()).hasSize(139);
        assertThat(page.items()).containsExactlyElementsOf(expected);
    }

    // 성공과 실패 요청을 모두 실제 요청 수에 누적하는지 확인
    @Test
    @DisplayName("성공과 실패 요청의 실제 요청 횟수 누적")
    void 성공과_실패_요청의_실제_요청_횟수_누적() {
        client.fetchPage(1);
        handler = exchange -> 응답(exchange, 500, "");
        실패();

        assertThat(client.requestCount()).isEqualTo(2);
        assertThat(requestCount).hasValue(2);
    }

    // 운영 설정의 요청별 연결 3초와 응답 10초 제한 확인
    @Test
    @DisplayName("요청별 연결과 응답 제한시간 설정")
    void 요청별_연결과_응답_제한시간_설정() {
        assertThat(AtPriceConfig.CONNECT_TIMEOUT).isEqualTo(Duration.ofSeconds(3));
        assertThat(AtPriceConfig.READ_TIMEOUT).isEqualTo(Duration.ofSeconds(10));
    }

    // 설정 객체 문자열의 인증키 원문 미포함과 잘못된 페이지 번호의 호출 전 거부 확인
    @Test
    @DisplayName("인증키 비노출과 페이지 번호 검증")
    void 인증키_비노출과_페이지_번호_검증() {
        assertThat(new AtPriceProperties(priceUrl, TRIMMED_KEY).toString()).doesNotContain(TRIMMED_KEY);
        assertThatThrownBy(() -> client.fetchPage(0)).isInstanceOf(IllegalArgumentException.class);
        assertThat(requestCount).hasValue(0);
        assertThat(client.requestCount()).isZero();
    }

    // aT 설정과 Client만 등록하는 DB 없는 테스트 컨텍스트
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AtPriceProperties.class)
    @Import({AtPriceConfig.class, AtPriceClient.class})
    static class AtPriceTestConfig {
    }

    // 지정한 주소와 인증키, 응답 제한시간의 로컬 서버 호출 객체 생성
    private AtPriceClient 호출_객체(String url, String serviceKey, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(readTimeout);
        return new AtPriceClient(
                RestClient.builder().requestFactory(factory).build(),
                new AtPriceProperties(url, serviceKey),
                JsonMapper.builder().build()
        );
    }

    // 테스트 리소스의 JSON 원문 조회
    private String 자료(String path) throws IOException {
        try (var stream = getClass().getResourceAsStream(path)) {
            assertThat(stream).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    // 기본 호출 객체의 실패 예외 반환
    private AtPriceException 실패() {
        return catchThrowableOfType(AtPriceException.class, () -> client.fetchPage(1));
    }

    // 서버의 처리 시점 제어와 실패 시 무한 대기 방지
    private void 대기(CountDownLatch release) {
        try {
            release.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    // 지정한 상태와 JSON 본문의 응답 전송, 빈 본문은 길이 정보 없이 전송
    private void 응답(HttpExchange exchange, int status, String body) throws IOException {
        try (exchange) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
        }
    }
}
