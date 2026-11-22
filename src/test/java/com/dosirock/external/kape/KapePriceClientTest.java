package com.dosirock.external.kape;

import com.dosirock.external.kape.config.KapePriceConfig;
import com.dosirock.external.kape.config.KapePriceProperties;
import com.dosirock.external.kape.dto.KapePriceItem;
import com.dosirock.external.kape.exception.KapePriceException;
import com.dosirock.external.kape.exception.KapePriceException.Reason;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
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

// 로컬 HTTP 서버를 사용한 KAPE 단일 요청과 XML 해석, 호출 실패 및 외부 접근 차단 검증
class KapePriceClientTest {

    private static final String SERVICE_KEY = " local+test/key= ";
    private static final String TRIMMED_KEY = "local+test/key=";
    private static final LocalDate DATE = LocalDate.of(2026, 11, 3);
    // 확인된 응답 필드로 구성한 모의 XML, 실제 API 원문과 구분
    private static final String ITEM = """
            <item><standYmd>20261103</standYmd><judgeKind>9908</judgeKind>
            <itemCd>01</itemCd><itemNm>흰우유</itemNm><grdNm>구분없음</grdNm>
            <unit>원/1L</unit><ntslPrc>2987</ntslPrc><minPrc>1000</minPrc></item>
            """;

    private final AtomicInteger requestCount = new AtomicInteger();
    private final BlockingQueue<String> rawQueries = new LinkedBlockingQueue<>();

    private HttpServer server;
    private ExecutorService serverExecutor;
    private String priceUrl;
    private KapePriceClient client;
    private volatile HttpHandler handler;

    // 실제 API와 분리한 임의 포트 서버와 응답 2초 제한의 호출 객체 준비
    @BeforeEach
    void 호출_환경_준비() throws IOException {
        serverExecutor = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(serverExecutor);
        handler = exchange -> 응답(exchange, 200, 정상_본문(ITEM));
        server.createContext("/price", exchange -> {
            requestCount.incrementAndGet();
            String query = exchange.getRequestURI().getRawQuery();
            if (query != null) {
                rawQueries.add(query);
            }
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

    // 자동 구성 시 인증키가 없어도 앱을 시작하고 실제 호출 전에만 설정 오류로 거부
    @Test
    @DisplayName("인증키 없는 KAPE 설정의 앱 시작과 호출 거부")
    void 인증키_없는_KAPE_설정의_앱_시작과_호출_거부() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        JacksonAutoConfiguration.class,
                        HttpMessageConvertersAutoConfiguration.class,
                        RestClientAutoConfiguration.class
                ))
                .withUserConfiguration(KapePriceTestConfig.class)
                .withPropertyValues("external.kape.price-url=" + priceUrl, "external.kape.service-key=")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(KapePriceClient.class);
                    KapePriceException exception = catchThrowableOfType(KapePriceException.class,
                            () -> context.getBean(KapePriceClient.class).fetch(DATE, "9908", "01"));
                    assertThat(exception.getReason()).isEqualTo(Reason.CONFIGURATION);
                    assertThat(exception.isRetryable()).isFalse();
                    assertThat(context.getBean(KapePriceClient.class).requestCount()).isZero();
                });
        assertThat(requestCount).hasValue(0);
    }

    // 날짜 형식과 코드의 선행 0, 인증키의 공백 제거와 1회 인코딩 확인
    @Test
    @DisplayName("날짜와 코드 및 인증키의 1회 인코딩")
    void 날짜와_코드_및_인증키의_1회_인코딩() throws InterruptedException {
        client.fetch(DATE, "9908", "01");

        String query = rawQueries.poll(5, TimeUnit.SECONDS);
        assertThat(query).contains(
                "serviceKey=local%2Btest%2Fkey%3D",
                "standYmd=20261103",
                "judgeKind=9908",
                "itemCd=01"
        );
        assertThat(query).doesNotContain("%25", "+", " ", "gradeName", "grdNm");
        assertThat(URLDecoder.decode(query, StandardCharsets.UTF_8)).contains("serviceKey=" + TRIMMED_KEY);
        assertThat(requestCount).hasValue(1);
    }

    // 항목 수와 무관하게 목록으로 반환하고 응답에서 사용하는 필드의 원문 유지
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    @DisplayName("단일 항목과 복수 항목의 원문 문자열 반환")
    void 단일_항목과_복수_항목의_원문_문자열_반환(int count) {
        handler = exchange -> 응답(exchange, 200, 정상_본문(ITEM.repeat(count)));

        List<KapePriceItem> items = client.fetch(DATE, "9908", "01");

        assertThat(items).hasSize(count).allSatisfy(item ->
                assertThat(item).isEqualTo(new KapePriceItem(
                        "20261103",
                        "9908",
                        "01",
                        "흰우유",
                        "구분없음",
                        "원/1L",
                        "2987"
                ))
        );
        assertThatThrownBy(items::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    // 숫자와 날짜를 여기서 해석하지 않고 미제공 필드도 가격 선택 단계로 전달
    @Test
    @DisplayName("해석 전 가격과 날짜 및 미제공 필드 유지")
    void 해석_전_가격과_날짜_및_미제공_필드_유지() {
        String body = ITEM.replace("20261103", "날짜아님")
                .replace("<ntslPrc>2987</ntslPrc>", "<ntslPrc>가격없음</ntslPrc>")
                .replace("<grdNm>구분없음</grdNm>", "");
        handler = exchange -> 응답(exchange, 200, 정상_본문(body));

        assertThat(client.fetch(DATE, "9908", "01")).singleElement().satisfies(item -> {
            assertThat(item.surveyDate()).isEqualTo("날짜아님");
            assertThat(item.price()).isEqualTo("가격없음");
            assertThat(item.gradeName()).isNull();
        });
    }

    // XML 선언의 인코딩을 따라 한글도 올바르게 해석하는지 확인
    @Test
    @DisplayName("XML 선언에 따른 문자 인코딩 해석")
    void XML_선언에_따른_문자_인코딩_해석() {
        handler = exchange -> {
            try (exchange) {
                byte[] bytes = ("<?xml version=\"1.0\" encoding=\"UTF-16\"?>" + 정상_본문(ITEM))
                        .getBytes(StandardCharsets.UTF_16);
                exchange.getResponseHeaders().set("Content-Type", "text/xml; charset=UTF-16");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        };

        assertThat(client.fetch(DATE, "9908", "01")).singleElement().satisfies(item ->
                assertThat(item.itemName()).isEqualTo("흰우유")
        );
    }

    // 가격 결과가 없는 정상 응답은 날짜 탐색을 계속할 수 있도록 빈 목록 반환
    @ParameterizedTest
    @ValueSource(strings = {"<body/>", "<body><items/></body>", "<body><items> </items></body>"})
    @DisplayName("결과 없는 정상 응답의 빈 목록")
    void 결과_없는_정상_응답의_빈_목록(String body) {
        handler = exchange -> 응답(exchange, 200,
                "<response><header><resultCode>00</resultCode></header>" + body + "</response>");

        assertThat(client.fetch(DATE, "9908", "01")).isEmpty();
    }

    // 정상 코드와 구조를 확인할 수 없는 응답은 원문을 제외한 응답 오류로 변환
    @ParameterizedTest
    @ValueSource(strings = {
            "", "{}", "<response>", "<error/>",
            "<response><body/></response>",
            "<response><header><resultCode>99</resultCode></header><body/></response>",
            "<response><header><resultCode>00</resultCode></header></response>",
            "<response><header><resultCode>00</resultCode></header><header/><body/></response>",
            "<response><header><resultCode>00</resultCode></header><body/><body/></response>",
            "<response><header><resultCode>00</resultCode></header><body><items>wrong</items></body></response>",
            "<response><header><resultCode>00</resultCode></header><body><items><![CDATA[wrong]]></items></body></response>",
            "<response><header><resultCode>00</resultCode></header><body><items><wrong/></items></body></response>",
            "<response><header><resultCode><value>00</value></resultCode></header><body/></response>"
    })
    @DisplayName("오류 코드와 잘못된 XML 구조의 응답 거부")
    void 오류_코드와_잘못된_XML_구조의_응답_거부(String body) {
        handler = exchange -> 응답(exchange, 200, body);

        KapePriceException exception = 실패();

        assertThat(exception.getReason()).isEqualTo(Reason.INVALID_RESPONSE);
        assertThat(exception.isRetryable()).isFalse();
        assertThat(exception.getCause()).isNull();
        assertThat(requestCount).hasValue(1);
    }

    // DTD와 외부 엔티티를 해석하지 않고 추가 요청 및 파서 오류 원문 출력도 차단
    @ParameterizedTest
    @ValueSource(strings = {"ENTITY", "DTD", "EXPANSION"})
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("DTD와 외부 엔티티의 거부 및 추가 접근 차단")
    void DTD와_외부_엔티티의_거부_및_추가_접근_차단(String type, CapturedOutput output) {
        String declaration = switch (type) {
            case "ENTITY" -> "<!DOCTYPE response [<!ENTITY outside SYSTEM '" + priceUrl + "/external'>]>";
            case "DTD" -> "<!DOCTYPE response SYSTEM '" + priceUrl + "/external'>";
            default -> "<!DOCTYPE response [<!ENTITY first 'content'><!ENTITY second '&first;&first;'>]>";
        };
        String item = type.equals("ENTITY") ? ITEM.replace("흰우유", "&outside;") : ITEM;
        handler = exchange -> 응답(exchange, 200, declaration + 정상_본문(item));

        KapePriceException exception = 실패();

        assertThat(exception.getReason()).isEqualTo(Reason.INVALID_RESPONSE);
        assertThat(exception.getCause()).isNull();
        assertThat(requestCount).hasValue(1);
        assertThat(output.getAll()).doesNotContain(priceUrl, TRIMMED_KEY, "DOCTYPE");
    }

    // HTTP 오류를 같은 실패 유형으로 구분하고 Client 내부 재요청과 오류 본문 노출 방지
    @ParameterizedTest
    @CsvSource({
            "400,BAD_REQUEST,false", "401,AUTHENTICATION,false", "403,AUTHENTICATION,false",
            "404,BAD_REQUEST,false", "429,BAD_REQUEST,false", "500,SERVER_ERROR,true",
            "502,SERVER_ERROR,true", "503,SERVER_ERROR,true"
    })
    @DisplayName("HTTP 상태별 실패 구분과 단일 호출 유지")
    void HTTP_상태별_실패_구분과_단일_호출_유지(int status, Reason reason, boolean retryable) {
        handler = exchange -> 응답(exchange, status, "upstream failure " + TRIMMED_KEY);

        KapePriceException exception = 실패();

        assertThat(exception.getReason()).isEqualTo(reason);
        assertThat(exception.isRetryable()).isEqualTo(retryable);
        assertThat(exception.getMessage()).doesNotContain(TRIMMED_KEY, "upstream failure", priceUrl);
        assertThat(exception.getCause()).isNull();
        assertThat(requestCount).hasValue(1);
        assertThat(client.requestCount()).isEqualTo(1);
    }

    // 응답 제한시간 초과를 연결 오류와 구분하고 추가 요청 없이 반환
    @Test
    @DisplayName("응답 시간 초과의 구분과 단일 호출 유지")
    void 응답_시간_초과의_구분과_단일_호출_유지() {
        CountDownLatch release = new CountDownLatch(1);
        handler = exchange -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            응답(exchange, 200, 정상_본문(ITEM));
        };
        KapePriceClient shortTimeout = 호출_객체(priceUrl, SERVICE_KEY, Duration.ofMillis(300));

        try {
            KapePriceException exception = catchThrowableOfType(KapePriceException.class,
                    () -> shortTimeout.fetch(DATE, "9908", "01"));
            assertThat(exception.getReason()).isEqualTo(Reason.TIMEOUT);
            assertThat(exception.isRetryable()).isTrue();
            assertThat(exception.getCause()).isNull();
            assertThat(requestCount).hasValue(1);
            assertThat(shortTimeout.requestCount()).isEqualTo(1);
        } finally {
            release.countDown();
        }
    }

    // 닫힌 포트의 운영체제별 거부 지연 대신 연결 수락 후 즉시 종료해 연결 오류 확인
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
            KapePriceClient closing = 호출_객체(
                    "http://127.0.0.1:" + socket.getLocalPort() + "/price",
                    SERVICE_KEY,
                    Duration.ofSeconds(2)
            );

            KapePriceException exception = catchThrowableOfType(KapePriceException.class,
                    () -> closing.fetch(DATE, "9908", "01"));

            assertThat(exception.getReason()).isEqualTo(Reason.NETWORK_ERROR);
            assertThat(exception.isRetryable()).isTrue();
            assertThat(exception.getCause()).isNull();
            assertThat(closing.requestCount()).isEqualTo(1);
        }
    }

    // 호출 스레드의 중단을 연결 오류와 구분하고 중단 상태 유지
    @Test
    @DisplayName("호출 중단의 실패 구분과 중단 상태 유지")
    void 호출_중단의_실패_구분과_중단_상태_유지() {
        Thread.currentThread().interrupt();
        try {
            KapePriceException exception = 실패();

            assertThat(exception.getReason()).isEqualTo(Reason.INTERRUPTED);
            assertThat(exception.isRetryable()).isFalse();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    // 원인 예외와 설정 문자열에서 인증키가 노출되지 않는지 확인
    @Test
    @DisplayName("설정 문자열과 XML 해석 오류의 인증키 비노출")
    @ExtendWith(OutputCaptureExtension.class)
    void 설정_문자열과_XML_해석_오류의_인증키_비노출(CapturedOutput output) {
        handler = exchange -> 응답(exchange, 200, "<broken>" + TRIMMED_KEY);

        KapePriceException exception = 실패();

        assertThat(new KapePriceProperties(priceUrl, SERVICE_KEY).toString())
                .doesNotContain(SERVICE_KEY, TRIMMED_KEY);
        assertThat(exception.toString()).doesNotContain(TRIMMED_KEY, priceUrl);
        assertThat(exception.getCause()).isNull();
        assertThat(output.getAll()).doesNotContain(TRIMMED_KEY, priceUrl, "Fatal Error");
    }

    // 실제 요청 전 날짜와 코드의 필수값 검증
    @Test
    @DisplayName("조회 날짜와 코드 누락 거부")
    void 조회_날짜와_코드_누락_거부() {
        assertThatThrownBy(() -> client.fetch(null, "9908", "01"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.fetch(DATE, " ", "01"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.fetch(DATE, "9908", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(requestCount).hasValue(0);
        assertThat(client.requestCount()).isZero();
    }

    // 주소 누락과 잘못된 URI는 요청 주소나 인증키를 담지 않는 설정 오류로 반환
    @ParameterizedTest
    @ValueSource(strings = {"", " ", "http://[invalid"})
    @DisplayName("호출 주소 누락과 형식 오류 거부")
    void 호출_주소_누락과_형식_오류_거부(String url) {
        KapePriceClient invalid = 호출_객체(url, SERVICE_KEY, Duration.ofSeconds(2));

        KapePriceException exception = catchThrowableOfType(KapePriceException.class,
                () -> invalid.fetch(DATE, "9908", "01"));

        assertThat(exception.getReason()).isEqualTo(Reason.CONFIGURATION);
        assertThat(exception.getCause()).isNull();
        assertThat(exception.getMessage()).doesNotContain(TRIMMED_KEY);
        assertThat(requestCount).hasValue(0);
        assertThat(invalid.requestCount()).isZero();
    }

    // 성공과 실패 요청을 모두 실제 요청 수에 누적하는지 확인
    @Test
    @DisplayName("성공과 실패 요청의 실제 요청 횟수 누적")
    void 성공과_실패_요청의_실제_요청_횟수_누적() {
        client.fetch(DATE, "9908", "01");
        handler = exchange -> 응답(exchange, 500, "");
        실패();

        assertThat(client.requestCount()).isEqualTo(2);
        assertThat(requestCount).hasValue(2);
    }

    // 운영 설정의 개별 요청 제한시간 확인
    @Test
    @DisplayName("요청별 연결과 응답 제한시간 설정")
    void 요청별_연결과_응답_제한시간_설정() {
        assertThat(KapePriceConfig.CONNECT_TIMEOUT).isEqualTo(Duration.ofSeconds(3));
        assertThat(KapePriceConfig.READ_TIMEOUT).isEqualTo(Duration.ofSeconds(10));
    }

    // 자동 구성과 KAPE 호출에 필요한 빈만 등록하는 테스트 설정
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(KapePriceProperties.class)
    @Import({KapePriceConfig.class, KapePriceClient.class})
    static class KapePriceTestConfig {
    }

    // 지정한 주소와 인증키 및 응답 제한시간을 적용한 로컬 호출 객체 생성
    private KapePriceClient 호출_객체(String url, String serviceKey, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(readTimeout);
        return new KapePriceClient(
                RestClient.builder().requestFactory(factory).build(),
                new KapePriceProperties(url, serviceKey)
        );
    }

    // 정상 코드와 지정한 가격 항목을 포함하는 모의 XML 구성
    private String 정상_본문(String items) {
        return "<response><header><resultCode>00</resultCode></header><body><items>"
                + items + "</items></body></response>";
    }

    // 기본 호출 객체의 실패 예외 반환
    private KapePriceException 실패() {
        return catchThrowableOfType(KapePriceException.class, () -> client.fetch(DATE, "9908", "01"));
    }

    // 지정한 HTTP 상태와 UTF-8 XML 본문의 응답 전송
    private void 응답(HttpExchange exchange, int status, String body) throws IOException {
        try (exchange) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/xml; charset=UTF-8");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
        }
    }
}
