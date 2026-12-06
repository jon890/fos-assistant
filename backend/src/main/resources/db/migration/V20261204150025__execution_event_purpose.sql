-- Control Plane 브라우저 도구의 선택 인자 purpose(무엇을 위한 조작인지 한 줄)를 그 도구의 끝 사건 줄에 적는다(docs/features/agent/multi-task-card/design.md 의 「작업 과정과 조작 수」).
-- 모델이 쓴 글이라 가린 뒤 사용자 데이터 key 로 암호화한다. 칸의 뜻과 AAD 는 backend/docs/data-schema.md 의 「execution_event」 가 갖는다.
ALTER TABLE execution_event ADD COLUMN purpose_text VARCHAR(512) NULL COMMENT '브라우저 도구가 받은 조작 목적. 가린 뒤 평문 80자에서 자르고 purpose_key_id 로 감싼다. 목적을 받지 않은 줄과 지운 대화의 줄은 NULL';
ALTER TABLE execution_event ADD COLUMN purpose_key_id BIGINT NULL COMMENT 'purpose_text 를 감싼 사용자 데이터 key. 평문이거나 목적이 없으면 NULL';
