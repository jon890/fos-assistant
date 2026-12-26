-- 예약 작업이 사용자가 시킨 되돌릴 수 있는 쓰기를 하는 근거다(docs/features/proactive/scheduled-write-permission/design.md 의 "사용자가 정한 지시", "시킨 쓰기 읽기").
-- 이미 있는 작업은 누가 지시를 적었는지 알 수 없어 채우지 않는다. 사용자가 다시 저장하기 전에는 읽기만 한다.
ALTER TABLE task
    ADD COLUMN user_instructed_at DATETIME(6) NULL COMMENT '사용자가 지금 지시를 정한 때(UTC). 비면 사용자가 정한 지시인지 모르고 발화는 읽기만 한다';

ALTER TABLE task
    ADD COLUMN instruction_unconfirmed BOOLEAN NOT NULL DEFAULT FALSE COMMENT '비서가 적은 지시를 사용자가 아직 확인하지 않았는가. 참이면 시각만 고친 저장으로 열리지 않는다';

ALTER TABLE task_run
    ADD COLUMN directed_writes TEXT NULL COMMENT '이 발화의 지시가 시킨 쓰기 도구의 등록 이름(JSON 배열). 비면 읽기만 한다';
