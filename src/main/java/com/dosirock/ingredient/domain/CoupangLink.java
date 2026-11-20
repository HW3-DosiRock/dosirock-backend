package com.dosirock.ingredient.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.net.URI;

// 서비스 재료에 연결된 쿠팡 구매용 제휴 URL 저장
@Entity
@Table(name = "coupang_links")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CoupangLink {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 구매 상품을 연결할 재료, 재료별 링크 한 건으로 제한
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ingredient_id", nullable = false, unique = true)
    private Ingredient ingredient;

    // 경로와 쿼리를 변경하지 않고 보관하는 구매 URL
    @Column(name = "url", nullable = false, columnDefinition = "text")
    private String url;

    // 생성자: 필수 재료와 HTTPS 주소 확인 후 제휴 URL 원문 보관
    public CoupangLink(Ingredient ingredient, String url) {
        if (ingredient == null || url == null || url.isBlank()) {
            throw new IllegalArgumentException("구매 링크의 재료와 URL은 필수입니다.");
        }
        URI address;
        try {
            address = URI.create(url);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("구매 링크는 올바른 HTTPS URL이어야 합니다.", exception);
        }
        if (!"https".equalsIgnoreCase(address.getScheme()) || address.getHost() == null) {
            throw new IllegalArgumentException("구매 링크는 올바른 HTTPS URL이어야 합니다.");
        }
        this.ingredient = ingredient;
        this.url = url;
    }
}
