-- 상품 고르기 카드 한 장이다(docs/features/connectors/purchase-flow/design.md 의 「PR3 상품 고르기 카드」).
-- 카드는 승인 줄보다 먼저 생기고 승인 없이 끝날 수 있어 수명이 승인 줄과 다르다. 칸의 뜻은 backend/docs/data-schema.md 의 「product_offer」 가 갖는다.
CREATE TABLE product_offer (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '카드 줄 번호',
    public_id BINARY(16) NOT NULL COMMENT '화면과 API 에 보이는 카드 번호',
    user_id BIGINT NOT NULL COMMENT '카드의 주인',
    conversation_id BIGINT NOT NULL COMMENT '카드가 뜬 대화',
    origin_execution_id BIGINT NOT NULL COMMENT '카드 도구를 부른 실행',
    connector_id VARCHAR(64) NOT NULL COMMENT '카드 원문을 낸 플러그인',
    binding_id BIGINT NOT NULL COMMENT '그 호출이 쓴 바인딩',
    dedupe_key VARCHAR(64) NOT NULL COMMENT '같은 도구 호출의 다시 오기를 한 줄로 묶는 열쇠',
    snapshot MEDIUMTEXT NOT NULL COMMENT '플러그인이 낸 카드 원문 JSON 의 암호문',
    snapshot_key_id BIGINT NOT NULL COMMENT 'snapshot 암호화에 쓴 사용자 데이터 key 번호',
    status VARCHAR(16) NOT NULL COMMENT 'OPEN, CHOSEN, CANCELLED, EXPIRED',
    expires_at DATETIME(6) NOT NULL COMMENT '판매처 단추를 끄는 시각. 만든 때부터 30분',
    choice VARCHAR(4096) NULL COMMENT '고른 판매처 번호와 이름, 주소, 옵션 글, 수량, 서버가 계산한 예상 합계, 시도 표식 JSON. CHOSEN 일 때만',
    action_id BIGINT NULL COMMENT '고른 뒤 열린 승인 줄(connector_action.id). 하나뿐이다',
    created_at DATETIME(6) NOT NULL COMMENT '카드를 저장한 시각',
    PRIMARY KEY (id),
    UNIQUE KEY uk_product_offer_public_id (public_id),
    UNIQUE KEY uk_product_offer_dedupe_key (dedupe_key),
    KEY idx_product_offer_conversation (conversation_id, user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '상품 고르기 카드. 승인 줄보다 먼저 생기고 고르면 승인 줄 하나를 낳는다';
