-- 런타임 추상화 PR2: 에이전트가 도는 Agent Runtime 과 실행이 실제로 돈 런타임을 적는다(docs/features/runtime-abstraction/design.md).
-- 새 표를 만들지 않는다. 지금 있는 줄은 기본값으로 모두 HERMES 다.
ALTER TABLE agent ADD COLUMN runtime VARCHAR(20) NOT NULL DEFAULT 'HERMES' COMMENT '이 에이전트의 새 실행이 도는 Agent Runtime. HERMES, ZEROCLAW 가운데 하나. 관리자만 바꾼다';
ALTER TABLE agent_execution ADD COLUMN runtime VARCHAR(20) NOT NULL DEFAULT 'HERMES' COMMENT '이 실행이 돈 Agent Runtime. 에이전트의 값을 시작할 때 옮겨 적는다. profile_name 은 그 런타임의 격리 단위다';
