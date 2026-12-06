ALTER TABLE chat_message ADD COLUMN notification_id BIGINT NULL COMMENT '기본 대화에 남긴 알림 줄이면 그 알림(notification.id). 응답이 그 알림의 갈 곳을 붙인다. 외래 키를 두지 않아 알림이 보관 기간으로 지워지면 글만 남는다. 다른 메시지는 NULL';
