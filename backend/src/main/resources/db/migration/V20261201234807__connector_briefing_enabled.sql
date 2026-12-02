ALTER TABLE connector_connection ADD COLUMN briefing_enabled BOOLEAN NOT NULL DEFAULT TRUE COMMENT '이 연결을 아침 브리핑에서 볼지 정한 사용자 설정';
