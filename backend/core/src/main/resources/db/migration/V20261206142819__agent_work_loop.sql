ALTER TABLE connector_action ADD COLUMN login_activity_at DATETIME(6) NULL COMMENT '로그인 카드를 마지막으로 조작한 시각. 없으면 카드를 연 시각부터 센다';
ALTER TABLE connector_action ADD COLUMN login_replacement_id BINARY(16) NULL COMMENT '이전 로그인을 대신하는 로그인 카드 또는 사이트 변경 선택 카드의 공개 번호';
ALTER TABLE connector_action ADD COLUMN login_dispatch VARCHAR(16) NULL COMMENT '사이트 변경 접수 뒤 로그인 요청의 처리 상태';
ALTER TABLE delegated_subtask ADD COLUMN login_expired_subtask_id BIGINT NULL COMMENT '로그인 기한이 지나 이 줄을 끝내게 한 하위 작업 번호';
ALTER TABLE delegated_subtask ADD COLUMN work_finish_reason VARCHAR(32) NULL COMMENT '일의 자동 결과 답을 생략한 이유. 첫 줄에만 남긴다';
ALTER TABLE delegated_subtask ADD COLUMN login_wait_handoff_id BINARY(16) NULL COMMENT '현재 시도가 기다리는 새 로그인 카드의 공개 번호';
ALTER TABLE delegated_subtask ADD COLUMN login_wait_execution_id BIGINT NULL COMMENT '기다리는 새 로그인 카드를 연 실행 번호';
