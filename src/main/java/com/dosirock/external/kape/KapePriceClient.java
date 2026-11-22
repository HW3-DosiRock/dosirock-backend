package com.dosirock.external.kape;

import com.dosirock.external.kape.config.KapePriceProperties;
import com.dosirock.external.kape.dto.KapePriceItem;
import com.dosirock.external.kape.exception.KapePriceException;
import com.dosirock.external.kape.exception.KapePriceException.Reason;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

// KAPE 소비자가격 API의 날짜와 품목별 단일 호출 및 XML 응답 해석
@Component
public class KapePriceClient {

    // 정상 응답의 결과 코드, 선행 0을 유지한 문자열 비교
    private static final String SUCCESS_CODE = "00";

    // 연결과 응답 제한시간을 적용한 KAPE 전용 HTTP Client
    private final RestClient restClient;
    // 실제 호출 시 확인할 호출 주소와 인증키
    private final KapePriceProperties properties;
    // 앱 시작 후 실제로 보낸 요청 수, 재시도도 각각 포함
    private final AtomicLong requestCount = new AtomicLong();

    // 생성자: KAPE 전용 Client와 호출 설정 연결
    public KapePriceClient(
            @Qualifier("kapePriceRestClient") RestClient restClient,
            KapePriceProperties properties
    ) {
        this.restClient = restClient;
        this.properties = properties;
    }

    // 지정 날짜와 축종 및 품목을 1회 조회, 날짜 탐색과 재시도는 수집 계층에서 담당
    public List<KapePriceItem> fetch(LocalDate date, String judgeKind, String itemCode) {
        if (date == null || !StringUtils.hasText(judgeKind) || !StringUtils.hasText(itemCode)) {
            throw new IllegalArgumentException("KAPE 조회 날짜와 축종 및 품목 코드는 필수입니다.");
        }
        // 인증키 없는 환경에서도 앱을 시작하고 실제 호출 직전에 설정 확인
        if (!StringUtils.hasText(properties.priceUrl()) || !StringUtils.hasText(properties.serviceKey())) {
            throw new KapePriceException(Reason.CONFIGURATION);
        }

        try {
            URI uri = requestUri(date, judgeKind, itemCode);
            requestCount.incrementAndGet();
            return restClient.get()
                    .uri(uri)
                    .accept(MediaType.APPLICATION_XML, MediaType.TEXT_XML)
                    // 기본 오류 응답 대신 고정된 실패 원인으로 변환해 요청 주소와 인증키 비노출
                    .exchange((request, response) -> {
                        if (!response.getStatusCode().is2xxSuccessful()) {
                            throw httpFailure(response.getStatusCode().value());
                        }
                        return readItems(response.getBody());
                    });
        } catch (ResourceAccessException exception) {
            // 연결과 수신 오류에서 중단과 시간 초과를 먼저 구분
            if (Thread.currentThread().isInterrupted()) {
                throw new KapePriceException(Reason.INTERRUPTED);
            }
            if (hasCause(exception, HttpTimeoutException.class)
                    || hasCause(exception, SocketTimeoutException.class)) {
                throw new KapePriceException(Reason.TIMEOUT);
            }
            throw new KapePriceException(Reason.NETWORK_ERROR);
        } catch (RestClientException exception) {
            throw new KapePriceException(Reason.INVALID_RESPONSE);
        } catch (IllegalArgumentException exception) {
            throw new KapePriceException(Reason.CONFIGURATION);
        }
    }

    // 앱 시작 후 실제로 보낸 요청 수, 수집 전후 값의 차이로 한 번의 수집 호출 횟수 계산
    public long requestCount() {
        return requestCount.get();
    }

    // 인증키는 공백 제거 후 URI 변수로 전달해 특수 문자까지 한 번만 인코딩
    private URI requestUri(LocalDate date, String judgeKind, String itemCode) {
        return UriComponentsBuilder.fromUriString(properties.priceUrl())
                .queryParam("serviceKey", "{serviceKey}")
                .queryParam("standYmd", date.format(DateTimeFormatter.BASIC_ISO_DATE))
                .queryParam("judgeKind", judgeKind)
                .queryParam("itemCd", itemCode)
                .encode()
                .buildAndExpand(properties.serviceKey().strip())
                .toUri();
    }

    // HTTP 상태별 호출 실패 구분, 서버의 오류 응답 내용은 보관하지 않음
    private KapePriceException httpFailure(int status) {
        if (status == 401 || status == 403) {
            return new KapePriceException(Reason.AUTHENTICATION);
        }
        if (status >= 500) {
            return new KapePriceException(Reason.SERVER_ERROR);
        }
        return new KapePriceException(Reason.BAD_REQUEST);
    }

    // XML 선언의 문자 인코딩을 따라 해석하고 정상 코드와 응답 구조 확인 후 행 변환
    private List<KapePriceItem> readItems(InputStream body) throws IOException {
        try {
            // DTD 선언과 외부 접근을 차단해 응답의 파일 읽기와 추가 네트워크 요청 방지
            DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultNSInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            var builder = factory.newDocumentBuilder();
            // 기본 파서의 오류 원문 출력 대신 예외로 전달하고 아래에서 고정 안내로 변환
            builder.setErrorHandler(new DefaultHandler() {
                // XML 검증 오류 전달
                @Override
                public void error(SAXParseException exception) throws SAXException {
                    throw exception;
                }

                // XML 해석을 중단한 오류 전달
                @Override
                public void fatalError(SAXParseException exception) throws SAXException {
                    throw exception;
                }
            });
            Element root = builder.parse(body).getDocumentElement();
            if (!"response".equals(root.getLocalName())
                    || !SUCCESS_CODE.equals(text(child(root, "header"), "resultCode"))) {
                throw new KapePriceException(Reason.INVALID_RESPONSE);
            }
            Element responseBody = child(root, "body");
            if (responseBody == null) {
                throw new KapePriceException(Reason.INVALID_RESPONSE);
            }

            // 빈 결과는 빈 목록으로 반환하고 숫자와 날짜의 유효성은 가격 선택 단계에서 확인
            List<KapePriceItem> items = new ArrayList<>();
            Element rows = child(responseBody, "items");
            if (rows != null) {
                for (Node node = rows.getFirstChild(); node != null; node = node.getNextSibling()) {
                    if (node instanceof Element row) {
                        if (!"item".equals(row.getLocalName())) {
                            throw new KapePriceException(Reason.INVALID_RESPONSE);
                        }
                        items.add(new KapePriceItem(
                                text(row, "standYmd"),
                                text(row, "judgeKind"),
                                text(row, "itemCd"),
                                text(row, "itemNm"),
                                text(row, "grdNm"),
                                text(row, "unit"),
                                text(row, "ntslPrc")
                        ));
                    } else if ((node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE)
                            && !node.getTextContent().isBlank()) {
                        throw new KapePriceException(Reason.INVALID_RESPONSE);
                    }
                }
            }
            return List.copyOf(items);
        } catch (ParserConfigurationException exception) {
            throw new KapePriceException(Reason.CONFIGURATION);
        } catch (SAXException exception) {
            throw new KapePriceException(Reason.INVALID_RESPONSE);
        }
    }

    // 바로 아래의 지정 요소 조회, 중복된 응답 구조는 임의 선택하지 않고 거부
    private Element child(Element parent, String name) {
        if (parent == null) {
            return null;
        }
        Element found = null;
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && name.equals(element.getLocalName())) {
                if (found != null) {
                    throw new KapePriceException(Reason.INVALID_RESPONSE);
                }
                found = element;
            }
        }
        return found;
    }

    // 숫자와 코드도 원문 문자열로 보관하고 미제공 필드는 null
    private String text(Element parent, String name) {
        Element element = child(parent, name);
        if (element == null) {
            return null;
        }
        for (Node node = element.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element) {
                throw new KapePriceException(Reason.INVALID_RESPONSE);
            }
        }
        return element.getTextContent();
    }

    // HTTP 호출 예외의 원인을 출력하지 않고 지정한 오류 유형 포함 여부만 확인
    private boolean hasCause(Throwable exception, Class<? extends Throwable> type) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }
}
