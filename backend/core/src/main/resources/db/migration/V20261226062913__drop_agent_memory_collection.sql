-- 에이전트마다 읽을 기억의 경계를 두지 않는다(backend/docs/adr/ADR-053). 어느 에이전트든 실행을 요청한 사람의 기억을 모든 영역에서 읽는다.
-- 에이전트마다 고른 영역과 그 변경 기록을 지운다. 되살릴 수 없다.
DROP TABLE agent_memory_collection_change;

DROP TABLE agent_memory_collection;
