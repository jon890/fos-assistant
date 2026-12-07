ALTER TABLE product_offer
    ADD COLUMN checkout_draft MEDIUMTEXT NULL COMMENT '실행과 주문서 조건을 봉인한 구매 준비 초안';

ALTER TABLE product_offer
    ADD COLUMN checkout_draft_key_id BIGINT NULL COMMENT '주문서 초안을 봉인한 사용자 데이터 key 번호';

CREATE INDEX idx_product_offer_user ON product_offer (user_id);
