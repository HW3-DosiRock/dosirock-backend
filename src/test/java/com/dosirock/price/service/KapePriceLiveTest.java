package com.dosirock.price.service;

import com.dosirock.external.kape.KapePriceClient;
import com.dosirock.external.kape.config.KapePriceConfig;
import com.dosirock.external.kape.config.KapePriceProperties;
import com.dosirock.external.kape.dto.KapePriceItem;
import com.dosirock.external.kape.service.KapePriceFetchService;
import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.price.domain.KapePriceSelector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

// 실행 조건: RUN_KAPE_LIVE_TESTS=true 설정, 실제 KAPE API 호출
// DB 없이 최근 7일 탐색과 7일 전 비교 날짜의 선택 결과를 확인하고 인증키를 제외한 자료 기록
class KapePriceLiveTest {

    // 외부 가격 매핑의 8종 조건: 재료명, 축종, 품목, 가격 구분명, 계산 단위
    private static final String CONDITIONS = """
            돼지 앞다리살,4304,25,구분없음,G
            삼겹살,4304,27,구분없음,G
            돼지 목살,4304,68,구분없음,G
            소고기(수입),4401,62,미국산,G
            삼겹살(수입),4402,27,구분없음,G
            닭고기,9901,99,구분없음,G
            달걀,9903,23,일반란,PIECE
            우유,9908,01,구분없음,ML
            """;

    // 애플리케이션의 .env를 적용하고 DB 없이 통신에 필요한 설정만 등록
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(
                    JacksonAutoConfiguration.class,
                    HttpMessageConvertersAutoConfiguration.class,
                    RestClientAutoConfiguration.class
            ))
            .withUserConfiguration(KapeLiveConfig.class);

    // 재료별로 당일부터 거꾸로 탐색한 선택 결과와 비교 날짜 결과, 유효 가격이 없는 재료 기록
    @Test
    @DisplayName("실제 KAPE 응답 수신과 8종 매핑의 가격 선택")
    void 실제_KAPE_응답_수신과_8종_매핑의_가격_선택() {
        assumeTrue("true".equals(System.getenv("RUN_KAPE_LIVE_TESTS")),
                "실호출은 RUN_KAPE_LIVE_TESTS=true일 때만 실행합니다.");
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            KapePriceFetchService fetchService = context.getBean(KapePriceFetchService.class);
            LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
            Map<String, KapePriceSelector.Selection> selections = new LinkedHashMap<>();
            Map<String, KapePriceSelector.Selection> comparisons = new LinkedHashMap<>();
            List<String> skipped = new ArrayList<>();

            // DB의 기존 이력 없이 모든 날짜를 실제로 받아 수집 Service와 같은 순서로 선택
            for (String line : CONDITIONS.lines().toList()) {
                String[] fields = line.split(",");
                var condition = new KapePriceSelector.Condition(
                        fields[1],
                        fields[2],
                        fields[3],
                        IngredientUnit.valueOf(fields[4])
                );
                Optional<KapePriceSelector.Selection> selection = Optional.empty();
                for (int days = 0; days < 7 && selection.isEmpty(); days++) {
                    selection = 선택(fetchService, condition, today.minusDays(days));
                }
                if (selection.isEmpty()) {
                    skipped.add(fields[0]);
                    continue;
                }
                assertThat(selection.get().baseUnit()).isEqualTo(condition.unit());
                selections.put(fields[0], selection.get());
                선택(fetchService, condition, selection.get().surveyDate().minusDays(7))
                        .ifPresent(comparison -> comparisons.put(fields[0], comparison));
            }

            // 요청 주소와 인증키는 제외하고 재료별 선택 결과만 보존
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            Path directory = Path.of("build", "kape-live", Instant.now().toString().replace(':', '-'));
            Files.createDirectories(directory);
            Files.writeString(directory.resolve("selections.json"), mapper.writeValueAsString(selections));
            Files.writeString(directory.resolve("comparisons.json"), mapper.writeValueAsString(comparisons));
            Files.writeString(directory.resolve("skipped-ingredients.json"), mapper.writeValueAsString(skipped));
            assertThat(selections.size() + skipped.size()).isEqualTo(8);
            assertThat(selections).isNotEmpty();
        });
    }

    // 지정 날짜의 실제 응답을 받아 매핑 조건의 가격 선택
    private Optional<KapePriceSelector.Selection> 선택(
            KapePriceFetchService fetchService,
            KapePriceSelector.Condition condition,
            LocalDate date
    ) {
        List<KapePriceSelector.Row> rows = fetchService.fetch(date, condition.judgeKind(), condition.itemCode())
                .stream()
                .map(this::행)
                .toList();
        return KapePriceSelector.select(condition, date, rows);
    }

    // 실제 수신 값을 도메인의 가격 선택 입력으로 변환
    private KapePriceSelector.Row 행(KapePriceItem item) {
        return new KapePriceSelector.Row(
                item.surveyDate(),
                item.judgeKind(),
                item.itemCode(),
                item.itemName(),
                item.gradeName(),
                item.unit(),
                item.price()
        );
    }

    // 실제 호출에 사용하는 KAPE 설정과 Client 및 재시도 Service 등록
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(KapePriceProperties.class)
    @Import({KapePriceConfig.class, KapePriceClient.class, KapePriceFetchService.class})
    static class KapeLiveConfig {
    }
}
