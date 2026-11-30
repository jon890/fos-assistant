-- 런타임 추상화 PR3: 실행 기록의 토큰 수를 어디서 얻었는지 적는다(docs/features/runtime-abstraction/design.md 의 「토큰 기록」).
-- 새 표를 만들지 않는다. 지금 있는 줄은 비워 둔다. 컬럼이 생기기 전의 줄은 모두 Hermes 가 응답으로 알려 준 값이다.
ALTER TABLE agent_execution ADD COLUMN token_source VARCHAR(20) NULL COMMENT '토큰 수의 출처. REPORTED(런타임이 알려 줌), UNAVAILABLE(런타임이 주지 않음), READ_FAILED(런타임의 기록을 읽지 못함). 비어 있으면 컬럼이 생기기 전의 줄이다';
