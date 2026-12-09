-- 넘겨받은 화면의 한 줄에 보일 비서 글이다(docs/features/browser/handoff-screen/design.md 의 「서버의 비서 글(3번)」, DECISION3).
-- 맡긴 일의 결과 판정이 handoff_note 를 읽으므로 그 칸을 쓰지 않고 새 칸을 둔다.
ALTER TABLE connector_action ADD COLUMN handoff_guide VARCHAR(2048) NULL COMMENT '넘겨받은 화면에 보일 비서 글(평문 40자 이하, 암호문은 base64url 이라 더 길다). handoff_guide_key_id 가 있으면 암호문이다. 없으면 NULL';
ALTER TABLE connector_action ADD COLUMN handoff_guide_key_id BIGINT NULL COMMENT 'handoff_guide 암호화에 쓴 사용자 데이터 key 번호. NULL 이면 handoff_guide 는 평문이거나 비어 있다';
