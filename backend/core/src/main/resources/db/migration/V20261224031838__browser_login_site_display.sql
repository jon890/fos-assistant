CREATE TABLE browser_login_site_display (
    site VARCHAR(253) NOT NULL COMMENT '로그인 사이트의 등록 도메인이다.',
    display_name VARCHAR(256) NULL COMMENT '익명 문서로 확인한 사이트 이름이다.',
    name_read_at DATETIME(6) NULL COMMENT '저장한 공개 이름을 읽기 시작한 시각이다.',
    icon_png VARBINARY(24576) NULL COMMENT '익명으로 받은 그림을 작은 정지 PNG로 바꾼 공개 파비콘이다.',
    icon_read_at DATETIME(6) NULL COMMENT '저장한 파비콘을 읽기 시작한 시각이다.',
    PRIMARY KEY (site)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='등록 도메인마다 확인한 공개 로그인 표시를 둔다.';

ALTER TABLE connector_action
    ADD COLUMN login_site_display MEDIUMTEXT NULL COMMENT '열린 로그인 카드가 처음 고른 공개 사이트 표시다.';
