-- 조용한 시간에 사람 없는 실행이 셸을 쓰고 결과 없이 끝나면, 알림 줄을 만들어 두고 조용한 시간이 끝난 뒤에 낸다(docs/features/agent/open-agent-tools/design.md 의 「조용한 시간에 미룬 알림」).
-- 새 테이블 없이 알림 줄에 보낼 시각 칸을 더한다. 칸의 뜻은 backend/docs/data-schema.md 의 「notification」 이 갖는다.
ALTER TABLE notification ADD COLUMN deliver_after DATETIME(6) NULL COMMENT '이 시각까지 목록, 읽지 않은 수, 웹 푸시, 기본 대화 알림 줄에 보이지 않는 미룬 알림의 보낼 시각(UTC). 보낸 줄과 미루지 않은 줄은 NULL';
ALTER TABLE notification ADD COLUMN target_execution_id BIGINT NULL COMMENT 'target_type 이 EXECUTION 일 때 가리키는 실행 기록의 루트 실행 번호. 그 밖에는 NULL';
CREATE INDEX idx_notification_deliver_after ON notification (deliver_after);
