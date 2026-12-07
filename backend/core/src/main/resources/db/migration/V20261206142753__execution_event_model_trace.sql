-- profile 플러그인이 보낸 모델 왕복과 턴 종료 표식을 실행 사건 줄로 남긴다(docs/features/admin/response-time-trends/design.md 의 "PR2에서 모델 왕복을 보낸다").
-- 칸의 뜻과 번호 매기기는 backend/docs/data-schema.md 의 "execution_event" 가 갖는다.
ALTER TABLE execution_event ADD COLUMN model_turn_key VARCHAR(64) NULL COMMENT 'MODEL_CALL, MODEL_TURN_END 줄의 Hermes 턴 ID SHA-256 소문자 16진수. 그 밖의 줄은 NULL';
ALTER TABLE execution_event ADD COLUMN model_request_key VARCHAR(64) NULL COMMENT 'MODEL_CALL 줄은 Hermes 요청 ID SHA-256 소문자 16진수, MODEL_TURN_END 줄은 end. 그 밖의 줄은 NULL';
ALTER TABLE execution_event ADD COLUMN model_call_sequence INT NULL COMMENT 'MODEL_CALL 줄의 턴 안 왕복 순번. 1부터. 그 밖의 줄은 NULL';
ALTER TABLE execution_event ADD COLUMN model_calls_expected INT NULL COMMENT 'MODEL_TURN_END 줄이 알린 그 턴의 고유 응답 수. 0 은 응답이 없었다는 뜻. 그 밖의 줄은 NULL';
ALTER TABLE execution_event ADD COLUMN cache_read_tokens BIGINT NULL COMMENT 'MODEL_CALL 줄의 캐시 읽기 토큰. NULL 은 공급자가 보고했는지 모른다는 뜻';
ALTER TABLE execution_event ADD COLUMN model_child_session BOOLEAN NULL COMMENT 'MODEL_CALL, MODEL_TURN_END 줄이 등록된 Hermes 하위 에이전트 session 의 것이면 참, 실행의 루트 session 이면 거짓. 그 밖의 줄은 NULL';
ALTER TABLE execution_event ADD COLUMN received_at DATETIME(6) NULL COMMENT 'MODEL_CALL, MODEL_TURN_END 줄을 Control Plane 이 받은 시각(UTC). 그 밖의 줄은 NULL';
CREATE UNIQUE INDEX uk_execution_model_trace ON execution_event (execution_id, hermes_session_id, model_turn_key, model_request_key);
