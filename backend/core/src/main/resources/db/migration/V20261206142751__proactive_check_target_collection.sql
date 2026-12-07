-- 하루 정리 실행(계기 MEMORY_ORGANIZE)이 다루는 collection 을 둔다. 다른 계기의 줄은 비어 있다.
-- 규칙은 docs/features/memory/memory-capture-rules/design.md 의 「하루 정리 실행」 이 갖는다.
ALTER TABLE proactive_check ADD COLUMN target_collection VARCHAR(64) NULL COMMENT '하루 정리 실행이 읽고 쓰는 collection key. MEMORY_ORGANIZE 계기만 채운다';
