package com.dosirock.price;

import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.repository.IngredientRepository;
import com.dosirock.price.domain.PriceMapping;
import com.dosirock.price.domain.PriceSource;
import com.dosirock.price.repository.PriceMappingRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// Flyway로 등록한 외부 API 가격 매핑의 재료 연결과 조회 조건 검증
@SpringBootTest
@Transactional // 지연 로딩을 사용하는 재료와 가격 매핑을 같은 트랜잭션에서 조회
class ExternalPriceMappingSeedTest {

    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private PriceMappingRepository priceMappingRepository;

    // 확정한 aT 코드와 재료 연결, 품종 제한 없음 및 미사용 KAPE 조건의 null 확인
    @ParameterizedTest
    @CsvSource(nullValues = "NULL", textBlock = """
            고구마, 100, 151, 00, 04
            감자, 100, 152, 01, 04
            배추, 200, 211, NULL, 04
            양배추, 200, 212, 00, 04
            시금치, 200, 213, 00, 04
            상추, 200, 214, 02, 04
            오이, 200, 223, 02, 04
            애호박, 200, 224, 01, 04
            토마토, 200, 225, 00, 04
            무, 200, 231, NULL, 04
            당근, 200, 232, 01, 04
            오이맛고추, 200, 242, 04, 04
            꽈리고추, 200, 242, 02, 04
            청양고추, 200, 242, 03, 04
            양파, 200, 245, 00, 04
            대파, 200, 246, 00, 04
            쪽파, 200, 246, 02, 04
            고춧가루, 200, 248, 00, 04
            가지, 200, 251, 00, 04
            미나리, 200, 252, 00, 04
            깻잎, 200, 253, 00, 04
            부추, 200, 254, 00, 04
            마늘, 200, 258, 01, 04
            깨, 300, 312, 01, 04
            느타리버섯, 300, 315, 00, 04
            팽이버섯, 300, 316, 00, 04
            새송이버섯, 300, 317, 00, 04
            마른멸치, 600, 638, 00, 27
            """)
    @DisplayName("aT 가격 매핑 28종의 재료 연결과 조회 조건 일치")
    void aT_가격_매핑_28종의_재료_연결과_조회_조건_일치(
            String name,
            String categoryCode,
            String itemCode,
            String varietyCode,
            String gradeCode
    ) {
        Ingredient ingredient = ingredientRepository.findAllByOrderByCategoryAscDisplayOrderAsc().stream()
                .filter(item -> item.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("등록되지 않은 재료: " + name));
        PriceMapping mapping = priceMappingRepository.findByIngredientId(ingredient.getId())
                .orElseThrow(() -> new AssertionError("등록되지 않은 가격 매핑: " + name));

        assertThat(mapping.getIngredient().getId()).isEqualTo(ingredient.getId());
        assertThat(mapping.getSource()).isEqualTo(PriceSource.AT);
        assertThat(mapping.getAtSeCode()).isEqualTo("01");
        assertThat(mapping.getAtCategoryCode()).isEqualTo(categoryCode);
        assertThat(mapping.getAtItemCode()).isEqualTo(itemCode);
        assertThat(mapping.getAtVarietyCode()).isEqualTo(varietyCode);
        assertThat(mapping.getAtGradeCode()).isEqualTo(gradeCode);
        assertThat(mapping.getKapeJudgeKind()).isNull();
        assertThat(mapping.getKapeItemCode()).isNull();
        assertThat(mapping.getKapeGradeName()).isNull();
    }

    // 다른 출처의 매핑이 존재해도 aT 출처의 재료 28종만 반환하는지 확인
    @Test
    @DisplayName("aT 가격 매핑의 재료 목록과 출처별 구성")
    void aT_가격_매핑의_재료_목록과_출처별_구성() {
        List<PriceMapping> mappings = priceMappingRepository.findAllBySourceIn(List.of(PriceSource.AT));

        assertThat(mappings).hasSize(28)
                .extracting(mapping -> mapping.getIngredient().getName())
                .containsExactlyInAnyOrder(
                        "고구마",
                        "감자",
                        "배추",
                        "양배추",
                        "시금치",
                        "상추",
                        "오이",
                        "애호박",
                        "토마토",
                        "무",
                        "당근",
                        "오이맛고추",
                        "꽈리고추",
                        "청양고추",
                        "양파",
                        "대파",
                        "쪽파",
                        "고춧가루",
                        "가지",
                        "미나리",
                        "깻잎",
                        "부추",
                        "마늘",
                        "깨",
                        "느타리버섯",
                        "팽이버섯",
                        "새송이버섯",
                        "마른멸치"
                );
    }
}
