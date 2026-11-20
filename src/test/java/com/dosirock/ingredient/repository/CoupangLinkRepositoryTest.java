package com.dosirock.ingredient.repository;

import com.dosirock.ingredient.domain.CoupangLink;
import com.dosirock.ingredient.domain.Ingredient;
import com.dosirock.ingredient.domain.IngredientCategory;
import com.dosirock.ingredient.domain.IngredientManagementType;
import com.dosirock.ingredient.domain.IngredientUnit;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 구매 링크의 초기 데이터와 PostgreSQL 저장, 조회 및 제약 검증
@SpringBootTest
@Transactional // 초기 링크는 유지하고 테스트에서 추가하거나 삭제한 값은 롤백
class CoupangLinkRepositoryTest {

    private static final String URL = "https://link.coupang.com/a/test?subId=sample&value=1";

    @Autowired
    private CoupangLinkRepository coupangLinkRepository;
    @Autowired
    private IngredientRepository ingredientRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    // 제공된 제휴 URL과 연결 재료의 저장값 일치 확인
    @ParameterizedTest
    @CsvSource(textBlock = """
            다진 마늘, https://link.coupang.com/a/iPEq34Xh9g
            설탕, https://link.coupang.com/a/iPExb9wiDA
            조미료, https://link.coupang.com/a/iPE0djzxfg
            굴소스, https://link.coupang.com/a/iPEOJ6zO5A
            참치액젓, https://link.coupang.com/a/iPFhbEyh8C
            미림(맛술), https://link.coupang.com/a/iPFii4uTmf
            소금, https://link.coupang.com/a/iPFjst16ey
            멸치액젓, https://link.coupang.com/a/iPFrMnEQAS
            새우젓, https://link.coupang.com/a/iPFtHNXqxM
            건다시마, https://link.coupang.com/a/iPFy1zzJhA
            마른미역, https://link.coupang.com/a/iPFAXR5G4O
            양상추, https://link.coupang.com/a/iPFKf0HOYS
            콩나물, https://link.coupang.com/a/iPFLQn0rHo
            양송이버섯, https://link.coupang.com/a/iPFNaOT4WO
            표고버섯, https://link.coupang.com/a/iPFOoDvoXc
            북어, https://link.coupang.com/a/iPFQfi2pBk
            """)
    @DisplayName("초기 구매 링크의 재료 연결과 URL 일치")
    void 초기_구매_링크의_재료_연결과_URL_일치(String name, String url) {
        Ingredient ingredient = ingredientRepository.findAllByOrderByCategoryAscDisplayOrderAsc().stream()
                .filter(item -> item.getName().equals(name))
                .findFirst()
                .orElseThrow();

        var links = coupangLinkRepository.findAllByIngredientIdIn(List.of(ingredient.getId()));

        assertThat(links).singleElement().satisfies(link -> {
            assertThat(link.getIngredient().getId()).isEqualTo(ingredient.getId());
            assertThat(link.getUrl()).isEqualTo(url);
        });
    }

    // 제공되지 않은 재료에 임의 구매 링크가 생성되지 않는지 확인
    @Test
    @DisplayName("초기 구매 링크 16종 등록")
    void 초기_구매_링크_16종_등록() {
        assertThat(coupangLinkRepository.count()).isEqualTo(16);
    }

    // 영속성 컨텍스트를 비운 뒤에도 URL의 쿼리와 경로 원문 보존 확인
    @Test
    @DisplayName("구매 링크 저장과 URL 원문 재조회")
    void 구매_링크_저장과_URL_원문_재조회() {
        Ingredient ingredient = ingredient(1);
        CoupangLink saved = coupangLinkRepository.saveAndFlush(new CoupangLink(ingredient, URL));
        entityManager.clear();

        CoupangLink found = coupangLinkRepository.findById(saved.getId()).orElseThrow();

        assertThat(found.getId()).isPositive();
        assertThat(found.getIngredient().getId()).isEqualTo(ingredient.getId());
        assertThat(found.getUrl()).isEqualTo(URL);
    }

    // 조회 대상에 미등록 재료가 섞여도 등록된 링크만 반환하는지 확인
    @Test
    @DisplayName("재료별 일괄 조회와 미등록 링크 제외")
    void 재료별_일괄_조회와_미등록_링크_제외() {
        Ingredient first = ingredient(1);
        Ingredient second = ingredient(2);
        Ingredient missing = ingredient(3);
        CoupangLink firstLink = coupangLinkRepository.saveAndFlush(new CoupangLink(first, URL));
        CoupangLink secondLink = coupangLinkRepository.saveAndFlush(new CoupangLink(second, URL + "&second=true"));

        var links = coupangLinkRepository.findAllByIngredientIdIn(
                List.of(first.getId(), second.getId(), missing.getId())
        );

        assertThat(links).extracting(CoupangLink::getId)
                .containsExactlyInAnyOrder(firstLink.getId(), secondLink.getId());
    }

    // 조회할 재료가 없으면 초기 링크를 반환하지 않는지 확인
    @Test
    @DisplayName("빈 재료 목록의 빈 구매 링크 반환")
    void 빈_재료_목록의_빈_구매_링크_반환() {
        assertThat(coupangLinkRepository.findAllByIngredientIdIn(List.of())).isEmpty();
    }

    // 같은 재료에 다른 구매 URL을 추가해도 유일 제약으로 거부되는지 확인
    @Test
    @DisplayName("재료별 구매 링크 중복 등록 거부")
    void 재료별_구매_링크_중복_등록_거부() {
        Ingredient ingredient = ingredient(1);
        coupangLinkRepository.saveAndFlush(new CoupangLink(ingredient, URL));

        assertThatThrownBy(() ->
                coupangLinkRepository.saveAndFlush(new CoupangLink(ingredient, URL + "&duplicate=true"))
        ).isInstanceOf(DataIntegrityViolationException.class);
    }

    // URL 입력이 있어도 연결 재료가 없는 객체 생성 거부 확인
    @Test
    @DisplayName("구매 링크의 재료 누락 거부")
    void 구매_링크의_재료_누락_거부() {
        assertThatThrownBy(() -> new CoupangLink(null, URL))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 주소 파싱 전에 URL 누락과 공백 입력 거부 확인
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    @DisplayName("구매 URL 누락과 공백 거부")
    void 구매_URL_누락과_공백_거부(String url) {
        assertThatThrownBy(() -> new CoupangLink(ingredient(1), url))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // HTTPS와 호스트가 없는 주소 및 URL 문법 오류 거부 확인
    @ParameterizedTest
    @ValueSource(strings = {
            "http://link.coupang.com/a/test", "/a/test", "https:///a/test",
            "https://", "https://invalid host/a/test", "https://link.coupang.com/%invalid"
    })
    @DisplayName("구매 URL 형식 오류 거부")
    void 구매_URL_형식_오류_거부(String url) {
        assertThatThrownBy(() -> new CoupangLink(ingredient(1), url))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 엔티티 생성자를 거치지 않은 입력도 DB 필수값과 공백 제약으로 거부되는지 확인
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n"})
    @DisplayName("DB의 구매 URL 누락과 공백 저장 거부")
    void DB의_구매_URL_누락과_공백_저장_거부(String url) {
        Ingredient ingredient = ingredient(1);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO coupang_links (ingredient_id, url) VALUES (?, ?)",
                ingredient.getId(),
                url
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    // 재료 없는 링크가 DB에 직접 저장되는 경우도 필수값과 외래 키로 거부 확인
    @ParameterizedTest
    @NullSource
    @ValueSource(longs = Long.MAX_VALUE)
    @DisplayName("DB의 재료 누락과 미등록 재료 참조 거부")
    void DB의_재료_누락과_미등록_재료_참조_거부(Long ingredientId) {
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO coupang_links (ingredient_id, url) VALUES (?, ?)",
                ingredientId,
                URL
        )).isInstanceOf(DataIntegrityViolationException.class);
    }

    // 구매 링크를 따로 삭제하지 않아도 재료 삭제 시 FK의 연쇄 삭제 적용 확인
    @Test
    @DisplayName("재료 삭제 시 구매 링크 연쇄 삭제")
    void 재료_삭제_시_구매_링크_연쇄_삭제() {
        Ingredient ingredient = ingredient(1);
        CoupangLink link = coupangLinkRepository.saveAndFlush(new CoupangLink(ingredient, URL));

        entityManager.clear();
        ingredientRepository.deleteById(ingredient.getId());
        ingredientRepository.flush();
        entityManager.clear();

        assertThat(coupangLinkRepository.findById(link.getId())).isEmpty();
    }

    // 기존 시드와 이름 및 분류 안 표시 순서가 겹치지 않는 테스트용 재료 생성
    private Ingredient ingredient(int order) {
        return ingredientRepository.saveAndFlush(new Ingredient(
                "구매링크테스트" + UUID.randomUUID(),
                IngredientCategory.BASIC,
                IngredientUnit.G,
                (short) 0,
                IngredientManagementType.PRESENCE,
                null,
                null,
                (short) (30000 + order)
        ));
    }
}
