-- 사용자마다 정하는 알림 설정을 둔다. 지금은 조용한 시간 하나다. 값이 없는 사용자는 전과 같은 22:00~07:00 을 쓴다.
ALTER TABLE app_user
    ADD COLUMN push_settings TEXT NULL COMMENT '알림 설정 JSON(version 1). quiet 에 조용한 시간의 켜짐(enabled)과 서비스 시간대의 시작(start), 끝(end) 시각을 HH:mm 으로 둔다. NULL 이면 켜짐, 22:00~07:00 이다';
