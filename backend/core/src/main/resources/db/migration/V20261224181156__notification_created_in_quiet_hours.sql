-- 알림이 생긴 때가 받는 사람의 조용한 시간이었는지 적는다. 이 칸이 생기기 전의 줄은 알 수 없어 거짓으로 둔다.
ALTER TABLE notification
    ADD COLUMN created_in_quiet_hours BOOLEAN NOT NULL DEFAULT FALSE
        COMMENT '알림이 생긴 때가 그때의 설정으로 받는 사람의 조용한 시간이었는가';
