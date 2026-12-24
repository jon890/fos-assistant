-- 연결마다 비서가 마지막으로 성공해 쓴 시각이다. 기존 연결은 쓴 시각을 알 수 없어 비워 둔다.
ALTER TABLE connector_connection
    ADD COLUMN last_used_at DATETIME(6) NULL COMMENT '비서가 이 연결의 도구를 마지막으로 성공해 쓴 시각(UTC). 쓴 적이 없으면 NULL';
