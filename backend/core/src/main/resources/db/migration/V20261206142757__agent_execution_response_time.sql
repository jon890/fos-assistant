-- 사람이 보낸 대화 turn 과 평가 문항의 응답 시간을 실행 줄에 남긴다(docs/features/admin/response-time-trends/design.md 의 "PR1에서 대화 실행을 기록한다").
-- 칸의 뜻과 쓰는 곳은 backend/docs/data-schema.md 의 "agent_execution" 이 갖는다. 이 칸이 생기기 전의 실행은 모두 비어 있고 채우지 않는다.
ALTER TABLE agent_execution ADD COLUMN response_scope VARCHAR(8) NULL COMMENT '응답 시간을 잰 실행의 범위. CHAT 은 사람이 보낸 turn, EVAL 은 평가 전용 사용자의 문항. 비면 재지 않은 실행';
ALTER TABLE agent_execution ADD COLUMN response_time_version INT NULL COMMENT '응답 시간 측정 버전. 지금은 1';
ALTER TABLE agent_execution ADD COLUMN response_started_at DATETIME(6) NULL COMMENT '사용자가 질문을 보낸 시각(UTC). 합친 대기 글은 가장 먼저 보낸 글의 시각';
ALTER TABLE agent_execution ADD COLUMN response_first_display_at DATETIME(6) NULL COMMENT '비서가 낸 첫 표시를 중계한 시각(UTC)';
ALTER TABLE agent_execution ADD COLUMN response_first_answer_at DATETIME(6) NULL COMMENT '답 글의 첫 조각을 중계한 시각(UTC)';
ALTER TABLE agent_execution ADD COLUMN response_answered_at DATETIME(6) NULL COMMENT '성공한 답을 저장한 시각(UTC)';
ALTER TABLE agent_execution ADD COLUMN response_done_at DATETIME(6) NULL COMMENT '묶음에 넣는 끝난 시각(UTC). 맡긴 결과가 있으면 마지막 결과가 전해진 시각. 순번과 함께 적는다';
ALTER TABLE agent_execution ADD COLUMN response_outcome VARCHAR(16) NULL COMMENT '묶음에 넣을 때의 실행 결과. SUCCEEDED, FAILED, CANCELLED';
ALTER TABLE agent_execution ADD COLUMN response_kind VARCHAR(16) NULL COMMENT '일의 종류. DELEGATED, BROWSER, TOOL, CHAT';
ALTER TABLE agent_execution ADD COLUMN response_prep_json VARCHAR(512) NULL COMMENT '질문을 보낸 때부터 제출까지 준비 시간 칸의 JSON(밀리초)';
ALTER TABLE agent_execution ADD COLUMN response_seq_all INT NULL COMMENT '사용자와 종류 안의 묶음 순번. 1부터';
ALTER TABLE agent_execution ADD COLUMN response_seq_tier INT NULL COMMENT '사용자, 종류, 모델 단계 안의 묶음 순번. 1부터';
ALTER TABLE agent_execution ADD COLUMN response_time_all_model_calls_json VARCHAR(512) NULL COMMENT '전체 단계 묶음의 20번째 실행에 마감 뒤 한 번 적는 왕복 집계 JSON';
ALTER TABLE agent_execution ADD COLUMN response_time_tier_model_calls_json VARCHAR(512) NULL COMMENT '단계별 묶음의 20번째 실행에 마감 뒤 한 번 적는 왕복 집계 JSON';
CREATE UNIQUE INDEX uk_agent_execution_response_all ON agent_execution (user_id, response_kind, response_seq_all);
CREATE UNIQUE INDEX uk_agent_execution_response_tier ON agent_execution (user_id, response_kind, model_tier, response_seq_tier);
CREATE INDEX idx_agent_execution_response_open ON agent_execution (response_scope, response_seq_all, response_answered_at);
