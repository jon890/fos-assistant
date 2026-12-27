-- 사람이 맡긴 스킬과 사람이 시작한 계획이 받을 때 정한 자기 구독을 적는다(docs/features/admin/usage-daily-quota/design.md 의 "저장").
-- 칸을 더하기만 한다. 이미 있는 줄은 비어 있고 지금까지의 규칙으로 돈다.
ALTER TABLE delegated_subtask
    ADD COLUMN model_category VARCHAR(64) NULL COMMENT '일을 받을 때 정한 자기 구독의 범주 id(provider 선언 id). quota_scope 가 PERSONAL 일 때만 있다';
