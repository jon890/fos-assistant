ALTER TABLE app_user ADD COLUMN provider_credentials TEXT NULL COMMENT '사용자가 넣은 개인 구독 토큰 항목의 JSON. 토큰은 주인의 데이터 key 로 감싼 암호문만 둔다';
