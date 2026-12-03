ALTER TABLE connector_connection ADD COLUMN secrets_sealed TEXT NULL COMMENT '연결 값 JSON 을 주인의 데이터 key 로 감싼 암호문. 칸이 없는 플러그인과 해제한 연결은 비어 있다';
ALTER TABLE connector_connection ADD COLUMN secrets_key_id BIGINT NULL COMMENT 'secrets_sealed 를 감싼 데이터 key 번호';
