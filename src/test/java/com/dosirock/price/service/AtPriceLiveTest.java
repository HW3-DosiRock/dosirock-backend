package com.dosirock.price.service;

import com.dosirock.external.at.AtPriceClient;
import com.dosirock.external.at.config.AtPriceConfig;
import com.dosirock.external.at.config.AtPriceProperties;
import com.dosirock.external.at.dto.AtPriceItem;
import com.dosirock.external.at.service.AtPriceFetchService;
import com.dosirock.ingredient.domain.IngredientUnit;
import com.dosirock.price.domain.AtPriceSelector;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

// 실행 조건: RUN_AT_LIVE_TESTS=true 설정, 실제 aT API 호출
// DB 없이 전체 응답 수신과 매핑 28종의 선택 결과를 확인하고 인증키를 제외한 자료 기록
class AtPriceLiveTest {

    // 외부 가격 매핑의 28종 조건, NULL은 배추와 무의 품종 제한 없음
    private static final String CONDITIONS = """
            고구마,100,151,00,04,G
            감자,100,152,01,04,G
            배추,200,211,NULL,04,PIECE
            양배추,200,212,00,04,PIECE
            시금치,200,213,00,04,G
            상추,200,214,02,04,G
            오이,200,223,02,04,PIECE
            애호박,200,224,01,04,PIECE
            토마토,200,225,00,04,G
            무,200,231,NULL,04,PIECE
            당근,200,232,01,04,G
            오이맛고추,200,242,04,04,G
            꽈리고추,200,242,02,04,G
            청양고추,200,242,03,04,G
            양파,200,245,00,04,G
            대파,200,246,00,04,G
            쪽파,200,246,02,04,G
            고춧가루,200,248,00,04,G
            가지,200,251,00,04,PIECE
            미나리,200,252,00,04,G
            깻잎,200,253,00,04,G
            부추,200,254,00,04,G
            마늘,200,258,01,04,G
            깨,300,312,01,04,G
            느타리버섯,300,315,00,04,G
            팽이버섯,300,316,00,04,G
            새송이버섯,300,317,00,04,G
            마른멸치,600,638,00,27,G
            """;

    // 애플리케이션의 .env를 적용하고 DB 없이 통신에 필요한 설정만 등록
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(
                    JacksonAutoConfiguration.class,
                    HttpMessageConvertersAutoConfiguration.class,
                    RestClientAutoConfiguration.class
            ))
            .withUserConfiguration(AtLiveConfig.class);

    // 전체 페이지 수신 후 재료별 선택 결과와 후보 없는 재료 기록
    @Test
    @DisplayName("실제 aT 응답 수신과 28종 매핑의 가격 선택")
    void 실제_aT_응답_수신과_28종_매핑의_가격_선택() {
        assumeTrue("true".equals(System.getenv("RUN_AT_LIVE_TESTS")),
                "실호출은 RUN_AT_LIVE_TESTS=true일 때만 실행합니다.");
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            List<AtPriceItem> items = context.getBean(AtPriceFetchService.class).fetchAll();
            assertThat(items).isNotEmpty();
            List<AtPriceSelector.Row> rows = items.stream().map(this::행).toList();
            var selections = new LinkedHashMap<String, AtPriceSelector.Selection>();
            List<String> skipped = new ArrayList<>();

            // DB의 기존 선택 이력 없이 현재 응답의 최신 조사일과 단가 기준으로 선택
            for (String line : CONDITIONS.lines().toList()) {
                String[] fields = line.split(",");
                var condition = new AtPriceSelector.Condition(
                        "01",
                        fields[1],
                        fields[2],
                        fields[3].equals("NULL") ? null : fields[3],
                        fields[4],
                        IngredientUnit.valueOf(fields[5])
                );
                var selection = AtPriceSelector.select(condition, null, rows);
                if (selection.isPresent()) {
                    assertThat(selection.get().baseUnit()).isEqualTo(condition.unit());
                    selections.put(fields[0], selection.get());
                } else {
                    skipped.add(fields[0]);
                }
            }

            // 요청 주소와 인증키는 제외하고 수신 행과 재료별 선택 결과만 보존
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            Path directory = Path.of("build", "at-live", Instant.now().toString().replace(':', '-'));
            Files.createDirectories(directory);
            Files.writeString(directory.resolve("items.json"), mapper.writeValueAsString(items));
            Files.writeString(directory.resolve("selections.json"), mapper.writeValueAsString(selections));
            Files.writeString(directory.resolve("skipped-ingredients.json"), mapper.writeValueAsString(skipped));
            assertThat(selections.size() + skipped.size()).isEqualTo(28);
            assertThat(selections).isNotEmpty();
        });
    }

    // 실제 수신 값을 도메인의 가격 선택 입력으로 변환
    private AtPriceSelector.Row 행(AtPriceItem item) {
        return new AtPriceSelector.Row(
                item.surveyDate(),
                item.seCode(),
                item.categoryCode(),
                item.itemCode(),
                item.itemName(),
                item.varietyCode(),
                item.varietyName(),
                item.gradeCode(),
                item.gradeName(),
                item.unit(),
                item.unitSize(),
                item.price(),
                item.weekAgoPrice()
        );
    }

    // 실제 호출에 사용하는 aT 설정과 Client 및 전체 페이지 수신 Service 등록
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AtPriceProperties.class)
    @Import({AtPriceConfig.class, AtPriceClient.class, AtPriceFetchService.class})
    static class AtLiveConfig {
    }
}
