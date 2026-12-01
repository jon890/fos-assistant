-- 런타임 추상화 방향 전환(docs/features/runtime-abstraction/spec.md DECISION25, 사용자 2026-11-30): ZeroClaw 를 런타임 종류에서 뺐다.
-- 그 이름이 남은 줄은 enum 으로 읽지 못하므로 바꾼다. 에이전트는 기본 런타임 Hermes 로 되돌리고, 지난 실행 기록은 런타임 중립 ACP 로 남긴다.
-- 칸의 COMMENT 에 남은 옛 이름은 데이터와 상관없어 고치지 않는다.
UPDATE agent SET runtime = 'HERMES' WHERE runtime = 'ZEROCLAW';
UPDATE agent_execution SET runtime = 'ACP' WHERE runtime = 'ZEROCLAW';
