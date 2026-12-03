-- 넘기기 카드에 보일 한 줄이다. 비서가 주문서까지 가는 길을 찾다 멈춘 단계(approval_resume 의 stuck)나 Control Plane 이 정한 확인 안내다.
-- 뜻은 backend/docs/data-schema.md 의 「connector_action」 이 갖는다. 넘기기 하나에 한 줄이라 새 테이블을 만들지 않는다.
ALTER TABLE connector_action ADD COLUMN handoff_note VARCHAR(2048) NULL COMMENT '넘기기 카드에 보일 한 줄(평문 200자 이하, 암호문은 base64url 이라 더 길다). handoff_note_key_id 가 있으면 암호문이다. 없으면 NULL';
ALTER TABLE connector_action ADD COLUMN handoff_note_key_id BIGINT NULL COMMENT 'handoff_note 암호화에 쓴 사용자 데이터 key 번호. NULL 이면 handoff_note 는 평문이거나 비어 있다';
