-- 사용자별 냉장고 재고 테이블 생성과 users의 재고 변경 버전 추가
CREATE TABLE inventory_items (
    -- 재고 식별자
    id BIGSERIAL,

    -- 재고를 보유한 사용자
    user_id BIGINT NOT NULL,

    -- 재고에 담은 서비스 공통 재료
    ingredient_id BIGINT NOT NULL,

    -- 수량 관리 재료의 현재 보유량, 기본 재료는 NULL
    -- 고정 소수 자릿수를 지정하지 않아 입력값의 DB 반올림 방지
    quantity NUMERIC,

    -- 수량 관리 재료의 소비기한, 기본 재료는 NULL
    expiration_date DATE,

    -- 재고 등록 시각
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    -- 재고 마지막 수정 시각
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT pk_inventory_items PRIMARY KEY (id),

    -- 사용자와 재료 조합당 재고 한 건으로 제한
    -- UNIQUE 인덱스의 user_id 선행 구성으로 사용자별 목록 조회 지원
    CONSTRAINT uq_inventory_items_user_ingredient UNIQUE (user_id, ingredient_id),

    -- 사용자 삭제 시 보유 재고도 함께 삭제
    CONSTRAINT fk_inventory_items_user FOREIGN KEY (user_id)
        REFERENCES users (id) ON DELETE CASCADE,

    -- 재고가 참조 중인 재료의 삭제 제한
    CONSTRAINT fk_inventory_items_ingredient FOREIGN KEY (ingredient_id)
        REFERENCES ingredients (id) ON DELETE NO ACTION,

    -- 보유량을 0 이상 99,999 이하로 제한
    -- 조리 완료의 자동 차감 후 0 유지 허용, 수동 저장의 양수 검증은 Service 담당
    -- 상한 비교로 양의 무한대와 NaN 저장도 거부
    CONSTRAINT chk_inventory_items_quantity_range CHECK (
        quantity IS NULL OR (quantity >= 0 AND quantity <= 99999)
    ),

    -- 보유량과 소비기한을 함께 저장하거나 둘 다 NULL로 저장
    -- 다른 테이블에 있는 재료별 관리 방식과 정밀도는 애플리케이션 검증 대상
    CONSTRAINT chk_inventory_items_management_fields CHECK (
        (quantity IS NULL AND expiration_date IS NULL)
        OR (quantity IS NOT NULL AND expiration_date IS NOT NULL)
    )
);

COMMENT ON TABLE inventory_items IS '사용자별 냉장고 재고';
COMMENT ON COLUMN inventory_items.id IS '재고 식별자';
COMMENT ON COLUMN inventory_items.user_id IS '재고를 보유한 사용자';
COMMENT ON COLUMN inventory_items.ingredient_id IS '재고에 담은 서비스 공통 재료';
COMMENT ON COLUMN inventory_items.quantity IS '수량 관리 재료의 현재 보유량, 기본 재료는 NULL';
COMMENT ON COLUMN inventory_items.expiration_date IS '수량 관리 재료의 소비기한, 기본 재료는 NULL';
COMMENT ON COLUMN inventory_items.created_at IS '재고 등록 시각';
COMMENT ON COLUMN inventory_items.updated_at IS '재고 마지막 수정 시각';

-- 계획 생성 이후 냉장고 변경 여부 판단용 버전 추가, 기존 계정과 신규 계정에 기본 0 적용
ALTER TABLE users
    ADD COLUMN inventory_version BIGINT NOT NULL DEFAULT 0,

    -- 재고 변경 버전의 음수 저장 방지
    ADD CONSTRAINT chk_users_inventory_version_non_negative CHECK (inventory_version >= 0);

COMMENT ON COLUMN users.inventory_version IS '계획 생성 이후 냉장고 변경 여부 판단용 재고 변경 버전';
