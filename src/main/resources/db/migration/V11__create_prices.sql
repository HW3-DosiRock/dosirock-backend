-- 재료별 대표 가격 출처와 외부 자료 선택 조건
CREATE TABLE price_mappings (
    -- 가격 매핑 식별자
    id BIGSERIAL,

    -- 대표 가격을 연결할 재료
    ingredient_id BIGINT NOT NULL,

    -- 가격 출처 코드(API 수집과 서버 등록 자료 구분)
    source VARCHAR(20) NOT NULL,

    -- aT 도소매 구분 코드
    at_se_code TEXT,
    -- aT 부류 코드
    at_category_code TEXT,
    -- aT 품목 코드
    at_item_code TEXT,
    -- aT 품종 코드, 품종 제한이 없거나 다른 출처이면 NULL
    at_variety_code TEXT,
    -- aT 등급 코드
    at_grade_code TEXT,

    -- KAPE 축종 코드
    kape_judge_kind TEXT,
    -- KAPE 품목 코드
    kape_item_code TEXT,
    -- KAPE 응답의 grdNm에서 선택할 가격 구분명
    kape_grade_name TEXT,

    CONSTRAINT pk_price_mappings PRIMARY KEY (id),

    -- 재료별 대표 가격 매핑 최대 1개로 제한
    CONSTRAINT uq_price_mappings_ingredient UNIQUE (ingredient_id),

    -- 가격 매핑이 연결된 재료의 삭제를 막아 가격 기록 보존
    CONSTRAINT fk_price_mappings_ingredient FOREIGN KEY (ingredient_id)
        REFERENCES ingredients (id) ON DELETE NO ACTION,

    -- 서비스에서 사용하는 가격 출처 코드만 허용
    CONSTRAINT chk_price_mappings_source CHECK (
        source IN ('AT', 'KAPE', 'REFERENCE_CSV', 'REFERENCE_SURVEY')
    ),
    -- 출처에 필요한 조건은 필수, 사용하지 않는 출처의 조건은 모두 NULL
    -- CHECK는 NULL 결과를 거부하지 않으므로 필수 조건의 IS NOT NULL 명시
    CONSTRAINT chk_price_mappings_source_conditions CHECK (
        CASE
            WHEN source = 'AT' THEN
                at_se_code IS NOT NULL AND BTRIM(at_se_code) <> ''
                AND at_category_code IS NOT NULL AND BTRIM(at_category_code) <> ''
                AND at_item_code IS NOT NULL AND BTRIM(at_item_code) <> ''
                AND (at_variety_code IS NULL OR BTRIM(at_variety_code) <> '')
                AND at_grade_code IS NOT NULL AND BTRIM(at_grade_code) <> ''
                AND kape_judge_kind IS NULL AND kape_item_code IS NULL AND kape_grade_name IS NULL
            WHEN source = 'KAPE' THEN
                kape_judge_kind IS NOT NULL AND BTRIM(kape_judge_kind) <> ''
                AND kape_item_code IS NOT NULL AND BTRIM(kape_item_code) <> ''
                AND kape_grade_name IS NOT NULL AND BTRIM(kape_grade_name) <> ''
                AND at_se_code IS NULL AND at_category_code IS NULL AND at_item_code IS NULL
                AND at_variety_code IS NULL AND at_grade_code IS NULL
            WHEN source IN ('REFERENCE_CSV', 'REFERENCE_SURVEY') THEN
                at_se_code IS NULL AND at_category_code IS NULL AND at_item_code IS NULL
                AND at_variety_code IS NULL AND at_grade_code IS NULL
                AND kape_judge_kind IS NULL AND kape_item_code IS NULL AND kape_grade_name IS NULL
            ELSE FALSE
        END
    )
);

COMMENT ON TABLE price_mappings IS '재료별 대표 가격 출처와 외부 자료 선택 조건';
COMMENT ON COLUMN price_mappings.id IS '가격 매핑 식별자';
COMMENT ON COLUMN price_mappings.ingredient_id IS '가격을 연결할 서비스 재료';
COMMENT ON COLUMN price_mappings.source IS '가격 출처 코드, AT: aT, KAPE: KAPE, REFERENCE_CSV: CSV 기준가격, REFERENCE_SURVEY: 직접 조사 기준가격';
COMMENT ON COLUMN price_mappings.at_se_code IS 'aT 도소매 구분 코드';
COMMENT ON COLUMN price_mappings.at_category_code IS 'aT 부류 코드';
COMMENT ON COLUMN price_mappings.at_item_code IS 'aT 품목 코드';
COMMENT ON COLUMN price_mappings.at_variety_code IS 'aT 품종 코드, 품종 제한이 없거나 다른 출처이면 NULL';
COMMENT ON COLUMN price_mappings.at_grade_code IS 'aT 등급 코드';
COMMENT ON COLUMN price_mappings.kape_judge_kind IS 'KAPE 축종 코드';
COMMENT ON COLUMN price_mappings.kape_item_code IS 'KAPE 품목 코드';
COMMENT ON COLUMN price_mappings.kape_grade_name IS 'KAPE 응답의 grdNm과 비교할 가격 구분명';

-- 조사일별 원본 가격과 계산 규격 및 실제 선택된 자료의 보관
CREATE TABLE price_histories (
    -- 가격 이력 식별자
    id BIGSERIAL,

    -- 재료와 가격 출처를 연결한 매핑
    mapping_id BIGINT NOT NULL,

    -- 제공처의 실제 가격 조사일
    survey_date DATE NOT NULL,

    -- 서버에서 자료를 수집하거나 등록한 UTC 시각
    fetched_at TIMESTAMPTZ NOT NULL,

    -- 조사한 가격(원)
    -- 고정 소수 자릿수를 지정하지 않아 원본 소수의 DB 반올림 방지
    price NUMERIC NOT NULL,

    -- 가격의 기준이 되는 수량
    base_quantity NUMERIC NOT NULL,

    -- 재료와 같은 계산 단위 코드
    base_unit VARCHAR(10) NOT NULL,

    -- aT 같은 응답 행의 지난주 가격, 비교 자료 부재 시 NULL
    week_ago_price NUMERIC,

    -- 가격 조사에 사용한 제품명, 제공되지 않으면 NULL
    product_name TEXT,

    -- 가격을 조사한 상품 URL 또는 사용한 자료의 식별 정보
    -- 직접 조사와 CSV 기준가격은 필수, aT와 KAPE는 NULL 허용
    basis TEXT,

    -- 실제 선택된 품목 코드
    selected_item_code TEXT,

    -- 실제 선택된 품목명
    selected_item_name TEXT,

    -- 실제 선택된 품종 코드
    selected_variety_code TEXT,

    -- 실제 선택된 품종명
    selected_variety_name TEXT,

    -- 실제 선택된 등급 코드
    selected_grade_code TEXT,

    -- 실제 선택된 등급 또는 가격 구분명
    selected_grade_name TEXT,

    -- 출처에서 확인한 원산지 설명, 제공되지 않으면 NULL
    origin_label TEXT,

    -- 계산 단위로 정규화하기 전의 단위 원문
    raw_unit TEXT,

    -- 출처가 제공한 수량과 규격 원문
    raw_unit_size TEXT,

    CONSTRAINT pk_price_histories PRIMARY KEY (id),

    -- 같은 매핑과 조사일의 중복 이력 방지
    CONSTRAINT uq_price_histories_mapping_survey_date UNIQUE (mapping_id, survey_date),

    -- 가격 이력이 연결된 매핑의 삭제를 막아 과거 조사 기록 보존
    CONSTRAINT fk_price_histories_mapping FOREIGN KEY (mapping_id)
        REFERENCES price_mappings (id) ON DELETE NO ACTION,

    -- 현재 가격을 유한한 양수로 제한
    -- Infinity 상한 비교로 양의 무한대와 그보다 크게 취급되는 NaN도 거부
    CONSTRAINT chk_price_histories_price CHECK (price > 0 AND price < 'Infinity'::numeric),

    -- 계산 기준 수량을 유한한 양수로 제한
    CONSTRAINT chk_price_histories_base_quantity CHECK (
        base_quantity > 0 AND base_quantity < 'Infinity'::numeric
    ),

    -- 계산 단위를 G(g), ML(ml), PIECE(개) 코드로 제한
    CONSTRAINT chk_price_histories_base_unit CHECK (base_unit IN ('G', 'ML', 'PIECE')),

    -- 지난주 가격은 0과 음수를 보존하되 무한대와 NaN은 거부
    CONSTRAINT chk_price_histories_week_ago_price CHECK (
        week_ago_price IS NULL
        OR (week_ago_price > '-Infinity'::numeric AND week_ago_price < 'Infinity'::numeric)
    ),

    -- 가격 조사 근거의 빈 문자열과 공백 문자열 거부
    CONSTRAINT chk_price_histories_basis CHECK (BTRIM(basis) <> '')
);

COMMENT ON TABLE price_histories IS '조사일별 원본 가격과 규격 및 선택된 자료';
COMMENT ON COLUMN price_histories.id IS '가격 이력 식별자';
COMMENT ON COLUMN price_histories.mapping_id IS '재료와 가격 출처를 연결한 매핑';
COMMENT ON COLUMN price_histories.survey_date IS '제공처의 실제 가격 조사일';
COMMENT ON COLUMN price_histories.fetched_at IS '서버에서 자료를 수집하거나 등록한 UTC 시각';
COMMENT ON COLUMN price_histories.price IS '조사한 가격(원), 표시용 반올림 미적용';
COMMENT ON COLUMN price_histories.base_quantity IS '가격의 기준이 되는 수량';
COMMENT ON COLUMN price_histories.base_unit IS '재료 단위와 일치하는 계산 단위 코드, G 또는 ML 또는 PIECE';
COMMENT ON COLUMN price_histories.week_ago_price IS 'aT 같은 응답 행의 지난주 원본 가격, 자료 부재 시 NULL';
COMMENT ON COLUMN price_histories.product_name IS '가격 조사에 사용한 제품명';
COMMENT ON COLUMN price_histories.basis IS '조사한 상품 URL 또는 자료 식별 정보, 직접 조사와 CSV 기준가격은 필수, aT와 KAPE는 NULL 허용';
COMMENT ON COLUMN price_histories.selected_item_code IS '실제 선택된 품목 코드';
COMMENT ON COLUMN price_histories.selected_item_name IS '실제 선택된 품목명';
COMMENT ON COLUMN price_histories.selected_variety_code IS '실제 선택된 품종 코드';
COMMENT ON COLUMN price_histories.selected_variety_name IS '실제 선택된 품종명';
COMMENT ON COLUMN price_histories.selected_grade_code IS '실제 선택된 등급 코드';
COMMENT ON COLUMN price_histories.selected_grade_name IS '실제 선택된 등급 또는 가격 구분명';
COMMENT ON COLUMN price_histories.origin_label IS '출처에서 확인한 원산지 설명, 자료에 없으면 NULL';
COMMENT ON COLUMN price_histories.raw_unit IS '출처가 제공한 단위 원문';
COMMENT ON COLUMN price_histories.raw_unit_size IS '출처가 제공한 수량과 규격 원문';
