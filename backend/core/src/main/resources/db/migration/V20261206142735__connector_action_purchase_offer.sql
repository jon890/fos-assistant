ALTER TABLE connector_action
    ADD COLUMN product_offer_id BIGINT NULL COMMENT '최종 결제 시도가 속한 상품 카드 번호';
