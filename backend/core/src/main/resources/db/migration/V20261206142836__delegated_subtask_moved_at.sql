ALTER TABLE delegated_subtask ADD COLUMN moved_at DATETIME(6) NULL COMMENT '카드를 맨 아래로 옮길 기준 시각, 사람 손을 기다리며 멈춘 마지막 시각';
