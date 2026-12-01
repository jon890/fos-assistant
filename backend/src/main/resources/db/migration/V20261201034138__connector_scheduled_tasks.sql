-- 플러그인이 선언한 정기 작업으로 만든 예약 작업을 그 선언에 잇는다(docs/features/proactive/spending-review/design.md 의 「task 의 새 컬럼」).
ALTER TABLE task ADD COLUMN connector_id VARCHAR(64) NULL COMMENT '이 작업을 선언한 플러그인 id. 사람이 만든 작업은 NULL';
ALTER TABLE task ADD COLUMN connector_task_key VARCHAR(40) NULL COMMENT '그 플러그인 선언의 정기 작업 id. 사람이 만든 작업은 NULL';
ALTER TABLE task ADD COLUMN connector_paused_at DATETIME(6) NULL COMMENT '연결 해제가 이 작업을 멈춘 시각(UTC). 사람이 상태를 바꾸면 NULL';
-- 지운 작업(ARCHIVED)도 줄이 남으므로 같은 선언으로 다시 만들지 않는다. 두 칸이 NULL 인 사람의 작업은 걸리지 않는다.
CREATE UNIQUE INDEX uk_task_owner_connector_key ON task (owner_user_id, connector_id, connector_task_key);
ALTER TABLE connector_connection ADD COLUMN settings_changed_at DATETIME(6) NULL COMMENT '칸 값이나 비밀 앞부분이 바뀌어 저장된 마지막 시각(UTC). 연결이 만든 작업의 직전 실행 시각은 이 뒤의 성공만 쓴다. 모르면 NULL';
