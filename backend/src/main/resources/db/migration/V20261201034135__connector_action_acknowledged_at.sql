ALTER TABLE connector_action ADD COLUMN acknowledged_at DATETIME(6) NULL COMMENT '결과를 모르는(UNKNOWN) 줄을 주인이 확인했다고 누른 시각(UTC). 상태는 UNKNOWN 그대로다. 누르지 않았으면 NULL';
