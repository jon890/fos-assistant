-- 대화의 기억 지우기가 이 버전의 값을 지운 때다(docs/features/memory/memory-capture-rules/design.md 의 「바로 지우기와 되돌리기」).
-- 되돌리기 시간이 끝나 확정되면 제목, 본문, 요약이 빈 값이 된다.
ALTER TABLE memory_revision
    ADD COLUMN erased_at DATETIME(6) NULL COMMENT '대화의 기억 지우기가 이 버전의 값을 지운 때. 확정되면 제목과 본문이 빈 값이다. 지우지 않았으면 NULL';
