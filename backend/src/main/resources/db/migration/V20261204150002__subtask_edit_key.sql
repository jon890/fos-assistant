-- 사람의 고침으로 하위 작업을 같은 자리에서 다시 하게 한 요청의 키들이다(docs/features/agent/multi-task-card/spec.md 의 DECISION32).
-- 같은 고침 요청이 다시 오면, 그 뒤 다른 고침이 있었어도 또 다시 줄 세우지 않고 처음과 같은 답을 돌려준다. 칸의 뜻은 backend/docs/data-schema.md 의 「delegated_subtask」 가 갖는다.
ALTER TABLE delegated_subtask ADD COLUMN edit_keys VARCHAR(1024) NULL COMMENT '이 줄을 고쳐 다시 하게 한 요청의 키와 순번. 최근 것부터 쉼표로 잇고 8개까지 둔다. 고친 적이 없으면 NULL';
