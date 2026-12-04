-- 사람의 고침으로 하위 작업을 같은 자리에서 다시 하게 한 요청의 키다(docs/features/agent/multi-task-card/spec.md 의 DECISION32).
-- 같은 고침 요청이 다시 오면 또 다시 줄 세우지 않고 처음과 같은 답을 돌려준다. 칸의 뜻은 backend/docs/data-schema.md 의 「delegated_subtask」 가 갖는다.
ALTER TABLE delegated_subtask ADD COLUMN edit_key VARCHAR(128) NULL COMMENT '이 줄을 마지막으로 고쳐 다시 하게 한 요청의 키와 순번. 고친 적이 없으면 NULL';
