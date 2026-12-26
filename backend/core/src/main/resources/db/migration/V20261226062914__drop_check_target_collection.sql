-- 하루 기억 정리는 실행 하나가 모든 영역을 본다(docs/adr/ADR-20261214-memory-organize-all-areas.md).
-- 영역 하나만 보던 실행의 영역 칸을 지운다. 실행의 영역 집합은 target_collections 가 갖는다.
ALTER TABLE proactive_check DROP COLUMN target_collection;
