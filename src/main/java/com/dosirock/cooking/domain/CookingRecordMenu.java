package com.dosirock.cooking.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

// 조리 완료 당시 메뉴 이름과 국 여부, 메뉴 표시 순번을 보관하는 값 타입
@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CookingRecordMenu {

    // 완료 당시 조리 메뉴 이름
    @Column(name = "name", nullable = false, columnDefinition = "text")
    private String name;

    // 국 또는 찌개 여부
    @Column(name = "soup", nullable = false)
    private boolean soup;

    // 같은 기록 안에서 메뉴를 보여줄 순번
    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    // 생성자: 완료 당시 메뉴 정보와 0 이상의 메뉴 표시 순번 보관
    public CookingRecordMenu(String name, boolean soup, int displayOrder) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("조리 기록의 메뉴 이름은 필수입니다.");
        }
        if (displayOrder < 0) {
            throw new IllegalArgumentException("메뉴 표시 순번은 0 이상이어야 합니다.");
        }
        this.name = name;
        this.soup = soup;
        this.displayOrder = displayOrder;
    }
}
