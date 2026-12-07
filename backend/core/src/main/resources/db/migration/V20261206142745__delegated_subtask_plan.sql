-- 비서가 맡기기 전에 보인 계획 카드다(docs/features/agent/plan-preview/design.md 의 「계획 저장」).
-- 계획은 아직 시작하지 않은 일이라 새 테이블 없이 하위 작업 줄의 상태(PLANNED, UNSTARTED)와 이 칸으로 둔다. 일의 값이라 같은 일의 줄마다 같은 값을 적는다.
-- 칸의 뜻과 계획 JSON 의 AAD 는 backend/docs/data-schema.md 의 「delegated_subtask」 가 갖는다.
ALTER TABLE delegated_subtask ADD COLUMN work_plan_text TEXT NULL COMMENT '계획 JSON(질문, 대화에서 읽은 조건, 단계 설명, 로그인 확인, 시작 때 확정한 조건). text_key_id 로 감싼다. 계획 없이 만든 일은 NULL';
ALTER TABLE delegated_subtask ADD COLUMN planned_at DATETIME(6) NULL COMMENT '계획을 마지막으로 만들거나 고친 시각(UTC). 24시간 기한의 기준이고 시작한 뒤에도 남는다. 계획 없이 만든 일은 NULL';
ALTER TABLE delegated_subtask ADD COLUMN start_requested_at DATETIME(6) NULL COMMENT '사람이 계획 카드의 이대로 시작을 누른 시각(UTC). 로그인을 먼저 볼 계획은 시작 전까지 시작 중이다';
