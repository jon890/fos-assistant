-- 결제 넘기기의 다시 알림 시계와 결제 할 일 연결 칸을 더한다(docs/features/connectors/payment-handoff/design.md 의 「다시 알림 시계와 할 일로 내리기(REQ7, REQ8, PR2)」).
-- 칸을 더하기만 한다. 칸의 뜻은 backend/docs/data-schema.md 가 갖는다.
ALTER TABLE connector_action ADD COLUMN payment_clock_from DATETIME(6) NULL COMMENT '첫 줄에만 있다. 다시 알림 시계가 센 시작 시각. 사람이 화면을 연 동안과 넘기기가 닫힌 뒤는 비어 있다';
ALTER TABLE connector_action ADD COLUMN payment_reminded TINYINT NOT NULL DEFAULT 0 COMMENT '첫 줄에만 쓴다. 지금 시계로 보낸 다시 알림 수';
CREATE INDEX idx_connector_action_payment_clock ON connector_action (payment_clock_from);
ALTER TABLE follow_up ADD COLUMN payment_action_id BIGINT NULL COMMENT '결제 할 일이면 그 결제 묶음 첫 줄(connector_action.id). 그 밖의 할 일은 비어 있다';
CREATE INDEX idx_follow_up_payment_action ON follow_up (payment_action_id);
