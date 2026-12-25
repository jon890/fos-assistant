-- 조건 지켜보기가 다시 켠 시각과 사용자의 처음 부탁을 갖는다(docs/features/proactive/condition-watch/design.md 의 「데이터의 자리」).
-- 두 칸이 생기기 전의 줄은 비워 둔다.
ALTER TABLE task
    ADD COLUMN resumed_at DATETIME(6) NULL COMMENT '멈춘 조건 지켜보기를 사용자가 마지막으로 다시 켠 시각(UTC). 만들기, 발화, 멈추기는 적지 않는다. NULL 이면 한 번도 다시 켜지 않았거나 지켜보기가 아니다';

ALTER TABLE task
    ADD COLUMN request_message_ids TEXT NULL COMMENT '조건 지켜보기의 처음 부탁과 그 뒤에 바꾼 조건이 담긴 사용자 메시지(chat_message.id) 번호의 JSON 배열. 10개까지다. 원문은 복사하지 않는다. NULL 이면 처음 부탁을 모르거나 지켜보기가 아니다';
