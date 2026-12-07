ALTER TABLE connector_connection
    ADD COLUMN last_purchase_card MEDIUMTEXT NULL COMMENT '마지막으로 확인한 결제 카드 참조의 암호문';

ALTER TABLE connector_connection
    ADD COLUMN last_purchase_card_key_id BIGINT NULL COMMENT '결제 카드 참조를 봉인한 사용자 데이터 key 번호';

ALTER TABLE connector_connection
    ADD COLUMN last_purchase_approved_at DATETIME(6) NULL COMMENT '마지막으로 확인한 결제의 승인 시각';
