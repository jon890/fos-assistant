-- 매일 깨우기와 사건 감지가 하루에 몇 번 알렸는지와, 알리지 않고 다음 아침 브리핑에 넘긴 결과를 적는다.
ALTER TABLE proactive_check
    ADD COLUMN announced_at DATETIME(6) NULL COMMENT '매일 깨우기나 사건 감지가 결과를 사용자에게 알리기로 한 시각(UTC). 다른 계기이거나 알리지 않았으면 NULL',
    ADD COLUMN held_for_briefing BOOLEAN NOT NULL DEFAULT FALSE COMMENT '알리지 않고 아침 브리핑에 넘기려고 남겨 둔 결과인가. 브리핑이 받으면 거짓으로 되돌린다',
    ADD INDEX idx_proactive_check_user_announced (user_id, announced_at);
