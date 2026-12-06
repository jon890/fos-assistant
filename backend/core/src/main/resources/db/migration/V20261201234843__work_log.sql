-- 에이전트가 실행한 쓰기, 보내기, 화면 조작, 셸 명령, 비밀값 꺼내기를 실행 전에 한 줄씩 남기는 작업 기록이다(ADR-20261203 / work-log).
-- 줄은 고치지 않는다. 결과는 한 번만 채우고, 대화를 지우면 원문만, 사용자를 지우면 줄을 지운다. 칸의 뜻은 backend/docs/data-schema.md 가 갖는다.
CREATE TABLE work_log (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '작업 기록 번호',
    public_id BINARY(16) NOT NULL COMMENT '화면과 API 에 보이는 공개 번호(UUID v7)',
    user_id BIGINT NOT NULL COMMENT '그 동작을 실행한 실행의 사용자. 그룹 공개 에이전트면 요청한 사람이다. 사용자 줄을 지우면 함께 지워진다',
    agent_id BIGINT NULL COMMENT '그 실행의 에이전트 번호. 에이전트가 지워져도 남아 외래 키를 두지 않는다. 실행이 없으면 비어 있다',
    agent_name VARCHAR(255) NULL COMMENT '기록할 때의 에이전트 이름. 실행이 없으면 비어 있다',
    conversation_public_id BINARY(16) NULL COMMENT '그 실행의 대화 공개 번호. 지운 대화가 있어 외래 키를 두지 않는다',
    execution_id BIGINT NULL COMMENT '그 실행의 agent_execution.id. 외래 키를 두지 않는다. 사람이 한 꺼내기처럼 실행이 없으면 비어 있다',
    kind VARCHAR(16) NOT NULL COMMENT 'WRITE 는 쓰기, SEND 는 보내기, BROWSER 는 화면 조작, SHELL 은 셸, SECRET 은 비밀값 꺼내기',
    target VARCHAR(255) NOT NULL COMMENT '대상 서비스나 사이트. 플러그인 이름, 호스트, 실행 공간, 저장한 로그인의 사이트',
    summary VARCHAR(500) NOT NULL COMMENT '사람 말 한 줄. 인자를 읽지 않고 선언한 제목과 대상으로 만든다',
    source_key VARCHAR(128) NOT NULL COMMENT '같은 동작을 두 번 쓰지 않게 하는 키. 사용자마다 유일하다',
    occurred_at DATETIME(6) NOT NULL COMMENT '실행 직전 시각(UTC)',
    result VARCHAR(16) NULL COMMENT 'DONE, FAILED, UNKNOWN 가운데 한 번만 채운다. 비어 있으면 확인 중이다',
    result_at DATETIME(6) NULL COMMENT '결과를 채운 시각(UTC)',
    raw_sealed MEDIUMTEXT NULL COMMENT '가린 인자 원문을 주인의 데이터 key 로 감싼 암호문. 64 KiB 를 넘으면 앞부분과 전체 길이, SHA-256 이다. 비밀값 줄과 원문을 지운 줄은 비어 있다',
    raw_key_id BIGINT NULL COMMENT 'raw_sealed 를 감싼 user_data_key.id. 외래 키를 두지 않는다',
    raw_erased_at DATETIME(6) NULL COMMENT '대화를 지워 원문을 지운 시각(UTC)',
    PRIMARY KEY (id),
    UNIQUE KEY uk_work_log_public_id (public_id),
    UNIQUE KEY uk_work_log_user_source (user_id, source_key),
    KEY idx_work_log_user_occurred (user_id, occurred_at),
    KEY idx_work_log_execution (execution_id),
    KEY idx_work_log_conversation (conversation_public_id),
    CONSTRAINT fk_work_log_user FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '에이전트가 실행한 동작의 고칠 수 없는 작업 기록';
