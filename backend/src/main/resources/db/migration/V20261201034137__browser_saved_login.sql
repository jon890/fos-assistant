-- 사용자가 사이트마다 저장한 로그인 정보와 그 사용 기록이다(docs/features/in-chat-login/design.md 의 「PR2 저장 표」).
-- 아이디와 비밀번호는 주인의 데이터 key 로 감싼 암호문만 둔다. 칸의 뜻은 backend/docs/data-schema.md 가 갖는다.
CREATE TABLE browser_saved_login (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '저장한 로그인 번호. AAD 에 들어가 암호문을 이 줄에 묶는다',
    user_id BIGINT NOT NULL COMMENT '주인 사용자. 사용자를 지우면 이 줄과 기록도 함께 지워진다',
    site VARCHAR(253) NOT NULL COMMENT '로그인 화면의 등록 도메인(소문자). 사용자마다 사이트 하나에 한 줄이다',
    login_host VARCHAR(253) NOT NULL COMMENT '저장할 때의 로그인 화면 호스트(소문자). 저장한 값은 이 호스트에만 넣는다',
    username_sealed VARCHAR(1024) NULL COMMENT '아이디의 암호문. 주인의 데이터 key 와 AES-GCM. 지운 줄은 비어 있다',
    password_sealed VARCHAR(1024) NULL COMMENT '비밀번호의 암호문. 주인의 데이터 key 와 AES-GCM. 지운 줄은 비어 있다',
    content_key_id BIGINT NULL COMMENT '두 암호문을 감싼 user_data_key.id. 외래 키를 두지 않는다. 지운 줄은 비어 있다',
    status VARCHAR(16) NOT NULL COMMENT 'READY 는 쓸 수 있음, RECHECK 는 비밀번호가 틀려 다시 확인이 필요함',
    enabled BOOLEAN NOT NULL COMMENT '사이트마다 「저장과 자동 다시 로그인」 스위치. 꺼지면 저장도 다시 로그인도 하지 않는다. 값을 지워도 남는다',
    saved_at DATETIME(6) NOT NULL COMMENT '값을 마지막으로 저장하거나 바꾼 시각(UTC)',
    last_used_at DATETIME(6) NULL COMMENT '저장한 값으로 마지막으로 다시 로그인한 시각(UTC). 쓴 적이 없으면 비어 있다',
    history MEDIUMTEXT NOT NULL COMMENT '사용 기록 JSON. 날과 종류, 까닭마다 묶은 항목(days)과 최근 1시간의 실제 시도 시각(attempts). 90일이 지난 항목은 지운다. 값과 아이디, 대화와 실행 번호는 넣지 않는다',
    version BIGINT NOT NULL COMMENT '낙관적 잠금',
    PRIMARY KEY (id),
    UNIQUE KEY uk_browser_saved_login_user_site (user_id, site),
    CONSTRAINT fk_browser_saved_login_user FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '사이트마다 저장한 로그인 정보와 사용 기록';
