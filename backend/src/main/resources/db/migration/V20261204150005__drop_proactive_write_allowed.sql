-- 먼저 살펴보기의 에이전트별 "쓰기 도구 허용" 칸을 지운다(스펙 open-agent-tools REQ6, DECISION6).
-- 쓰기 허용 값은 이제 살펴보기를 시작할 때 시작 종류로 정하고, 살펴보기 줄의 writes_allowed 칸에만 남는다.
ALTER TABLE agent DROP COLUMN proactive_check_writes_allowed;
