-- 결제 넘기기의 결제 묶음 칸과 다시 누르기, 확정 claim 칸을 더한다(docs/features/connectors/payment-handoff/design.md 의 「결제 묶음과 승인값의 보관」).
-- 묶음은 새 테이블이 아니라 넘기기 줄의 칸이다. 칸의 뜻은 backend/docs/data-schema.md 가 갖는다.
ALTER TABLE connector_action ADD COLUMN payment_root_id BIGINT NULL COMMENT '결제 묶음의 첫 줄 id. 첫 줄은 자기 id. 결제 넘기기가 아닌 줄은 비어 있다';
ALTER TABLE connector_action ADD COLUMN payment_flow TEXT NULL COMMENT '첫 줄에만 있는 결제 묶음 상태 JSON 의 암호문. 주인의 데이터 key 와 AES-GCM';
ALTER TABLE connector_action ADD COLUMN payment_flow_key_id BIGINT NULL COMMENT 'payment_flow 를 암호화한 데이터 key 번호';
ALTER TABLE connector_action ADD COLUMN payment_wait_since DATETIME(6) NULL COMMENT '첫 줄에만 있다. 묶음이 서버나 비서, 새 승인 카드를 기다리기 시작한 시각';
CREATE INDEX idx_connector_action_payment_root ON connector_action (payment_root_id);
CREATE INDEX idx_connector_action_payment_wait ON connector_action (payment_wait_since);
ALTER TABLE connector_action_execution ADD COLUMN resubmit_evidence TEXT NULL COMMENT '다시 누르기 직전에 새로 읽은 결제 증거의 암호문. content_key_id 를 함께 쓴다';
ALTER TABLE connector_action_execution ADD COLUMN resubmit_claimed_at DATETIME(6) NULL COMMENT '다시 누르기 claim 을 소비한 시각. 승인 하나에 한 번';
ALTER TABLE connector_action_execution ADD COLUMN confirm_claimed_at DATETIME(6) NULL COMMENT '인증 뒤 확정 단추 claim 을 소비한 시각. 승인 하나에 한 번';
