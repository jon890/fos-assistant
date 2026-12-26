-- 예약 작업이 사람이 허용한 쓰기를 하게 하는 칸이다(docs/features/proactive/scheduled-write-permission/design.md).
-- 이미 있는 줄은 모두 비워 둔다. 비어 있으면 지금처럼 바깥 서비스를 읽기만 한다.
ALTER TABLE agent_execution
    ADD COLUMN scheduled_run_id BIGINT NULL COMMENT '이 실행이 속한 예약 작업 발화(task_run.id). 지시문으로 도는 예약 작업의 기본 비서 실행과 그 일을 이어 가는 답만 채운다. 맡긴 하위 실행, 브리핑, 살펴보기, 지켜보기, 사람이 연 대화는 NULL 이고 쓰기 허용을 쓰지 못한다';

ALTER TABLE connector_action
    ADD COLUMN scheduled_run_id BIGINT NULL COMMENT '이 승인 줄을 만든 예약 작업 발화(task_run.id). 카드 한 장으로 묶을 때 쓴다. 예약 작업의 승인 줄이 아니면 NULL';

ALTER TABLE connector_action
    ADD COLUMN scheduled_task_id BIGINT NULL COMMENT '그 발화의 예약 작업. grant_scope 가 SCHEDULED_TASK 인 허용이 통하는 범위다. scheduled_run_id 와 함께 채우고 아니면 NULL';

ALTER TABLE connector_action
    MODIFY COLUMN grant_scope VARCHAR(16) NULL COMMENT '승인하면서 함께 준 허락의 범위. TOOL 은 그 사용자의 그 플러그인 그 도구에 통하는 상시 허락, CONVERSATION 은 그 대화의 그 에이전트 실행에서만 그 도구에 통하는 대화 허락, SCHEDULED_TASK 는 scheduled_task_id 의 예약 작업이 여는 모든 도구에 통하는 24시간 허용. 허락을 주지 않은 줄은 NULL';

ALTER TABLE app_user
    ADD COLUMN scheduled_write_on_at DATETIME(6) NULL COMMENT '사용자가 예약 작업의 쓰기를 영구로 켠 시각(UTC). 그 사용자의 모든 예약 작업에 통한다. 꺼져 있으면 NULL';
