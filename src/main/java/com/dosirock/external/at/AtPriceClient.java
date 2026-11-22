package com.dosirock.external.at;

import com.dosirock.external.at.config.AtPriceProperties;
import com.dosirock.external.at.dto.AtPriceItem;
import com.dosirock.external.at.dto.AtPricePage;
import com.dosirock.external.at.exception.AtPriceException;
import com.dosirock.external.at.exception.AtPriceException.Reason;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

// aT 최근일자 소매가격 API의 페이지 단위 단일 호출과 응답 및 실패 정보 변환
@Component
public class AtPriceClient {

    // 한 번에 받을 최대 행 수, 전체 페이지 수 계산에도 사용
    public static final int PAGE_SIZE = 1000;
    // 소매 가격만 조회하는 구분 코드
    private static final String RETAIL_CODE = "01";
    // 정상 응답의 결과 코드, 숫자가 아닌 문자열로 비교
    private static final String SUCCESS_CODE = "0";

    // 연결과 응답 제한시간을 적용한 aT 전용 HTTP Client
    private final RestClient restClient;
    // 실제 호출 시 확인할 호출 주소와 인증키
    private final AtPriceProperties properties;
    // aT 서버의 응답 JSON 해석
    private final ObjectMapper objectMapper;
    // 앱 시작 후 실제로 보낸 요청 수, 재시도도 각각 포함
    private final AtomicLong requestCount = new AtomicLong();

    // 생성자: aT 전용 Client와 설정 및 JSON 변환 객체 연결
    public AtPriceClient(
            @Qualifier("atPriceRestClient") RestClient restClient,
            AtPriceProperties properties,
            ObjectMapper objectMapper
    ) {
        this.restClient = restClient;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    // 소매 가격 한 페이지 1회 조회, 재시도는 호출하는 수집 계층 담당
    public AtPricePage fetchPage(int pageNo) {
        if (pageNo < 1) {
            throw new IllegalArgumentException("aT 조회 페이지 번호는 1 이상이어야 합니다.");
        }
        // 인증키 없는 테스트와 로컬 환경에서도 앱이 시작되도록 기본값을 비워 두고, 실제 호출 직전에 주소와 인증키 확인
        if (!StringUtils.hasText(properties.priceUrl()) || !StringUtils.hasText(properties.serviceKey())) {
            throw new AtPriceException(Reason.CONFIGURATION);
        }

        URI uri = requestUri(pageNo);
        requestCount.incrementAndGet();
        try {
            return restClient.get()
                    .uri(uri)
                    .accept(MediaType.APPLICATION_JSON)
                    // 성공과 실패를 같은 방식으로 판정하기 위해 기본 오류 처리 대신 exchange 사용
                    .exchange((request, response) -> {
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw httpFailure(response.getStatusCode().value());
                        }
                        String body = StreamUtils.copyToString(response.getBody(), StandardCharsets.UTF_8);
                        return readPage(body);
                    });
        } catch (ResourceAccessException exception) {
            // ResourceAccessException: 연결과 수신 단계의 입출력 오류, 중단과 시간 초과를 먼저 구분
            if (Thread.currentThread().isInterrupted()) {
                throw new AtPriceException(Reason.INTERRUPTED);
            }
            if (hasCause(exception, HttpTimeoutException.class)
                    || hasCause(exception, SocketTimeoutException.class)) {
                throw new AtPriceException(Reason.TIMEOUT);
            }
            throw new AtPriceException(Reason.NETWORK_ERROR);
        }
    }

    // 앱 시작 후 실제로 보낸 요청 수, 수집 전후 값의 차이로 한 번의 수집 호출 횟수 계산
    public long requestCount() {
        return requestCount.get();
    }

    // 요청 주소 구성, 인증키는 앞뒤 공백 제거 후 URI 변수로 전달해 한 번만 인코딩
    // UriComponentsBuilder#encode(): URI 변수의 +, /, = 같은 특수 문자까지 인코딩
    // 완성된 URI 객체를 그대로 전달해 RestClient에서 다시 인코딩하지 않음
    private URI requestUri(int pageNo) {
        return UriComponentsBuilder.fromUriString(properties.priceUrl())
                .queryParam("serviceKey", "{serviceKey}")
                .queryParam("pageNo", pageNo)
                .queryParam("numOfRows", PAGE_SIZE)
                .queryParam("returnType", "JSON")
                .queryParam("cond[se_cd::EQ]", RETAIL_CODE)
                .encode()
                .buildAndExpand(properties.serviceKey().strip())
                .toUri();
    }

    // HTTP 상태별 실패 원인 구분, 같은 요청으로 결과가 바뀔 수 있는 5xx만 재시도 대상
    private AtPriceException httpFailure(int status) {
        if (status == 401 || status == 403) {
            return new AtPriceException(Reason.AUTHENTICATION);
        }
        if (status >= 500) {
            return new AtPriceException(Reason.SERVER_ERROR);
        }
        return new AtPriceException(Reason.BAD_REQUEST);
    }

    // 결과 코드와 전체 건수 확인 후 행 목록 변환, 행 값의 숫자와 날짜 해석은 하지 않음
    private AtPricePage readPage(String body) {
        JsonNode response = readJson(body).path("response");
        JsonNode header = response.path("header");
        if (!header.isObject() || !SUCCESS_CODE.equals(header.path("resultCode").asString(""))) {
            throw new AtPriceException(Reason.INVALID_RESPONSE);
        }

        JsonNode totalCount = response.path("body").path("totalCount");
        // 음수와 정수 범위를 넘는 건수는 페이지 수를 계산할 수 없어 거부
        if (!totalCount.isIntegralNumber() || !totalCount.canConvertToInt() || totalCount.intValue() < 0) {
            throw new AtPriceException(Reason.INVALID_RESPONSE);
        }

        JsonNode rows = response.path("body").path("items").path("item");
        List<AtPriceItem> items = new ArrayList<>();
        // 결과가 없으면 items나 item이 비어 올 수 있어 배열일 때만 행으로 변환
        if (rows.isArray()) {
            for (JsonNode row : rows) {
                items.add(new AtPriceItem(
                        text(row, "exmn_ymd"),
                        text(row, "se_cd"),
                        text(row, "ctgry_cd"),
                        text(row, "item_cd"),
                        text(row, "item_nm"),
                        text(row, "vrty_cd"),
                        text(row, "vrty_nm"),
                        text(row, "grd_cd"),
                        text(row, "grd_nm"),
                        text(row, "unit"),
                        text(row, "unit_sz"),
                        text(row, "exmn_dd_prc"),
                        text(row, "ww1_bfr_prc")
                ));
            }
        }
        return new AtPricePage(totalCount.intValue(), items);
    }

    // aT 서버의 응답 내용을 예외에 포함하지 않는 JSON 해석
    private JsonNode readJson(String body) {
        try {
            JsonNode node = objectMapper.readTree(body);
            // 해석에 성공해도 null이 돌아오는 입력이 있어 반환값을 함께 확인
            if (node == null) {
                throw new AtPriceException(Reason.INVALID_RESPONSE);
            }
            return node;
        } catch (JacksonException exception) {
            throw new AtPriceException(Reason.INVALID_RESPONSE);
        }
    }

    // 행의 필드 원문 추출, 미제공과 null은 null
    private String text(JsonNode row, String field) {
        JsonNode value = row.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asString();
    }

    // 시간 초과가 ResourceAccessException 안에 감싸여 오므로 원인 사슬을 끝까지 확인
    private boolean hasCause(Throwable exception, Class<? extends Throwable> type) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }
}
