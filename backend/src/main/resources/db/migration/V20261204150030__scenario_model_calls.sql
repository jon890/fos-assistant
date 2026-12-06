ALTER TABLE quality_run
    ADD COLUMN model_calls_complete BOOLEAN NULL COMMENT '참이면 수집 완료, 거짓이면 수집 중 또는 미완료, NULL이면 집계 도입 전';

CREATE TABLE quality_model_call (
    quality_run_id BIGINT NOT NULL COMMENT '시나리오 또는 묶음 평가 번호',
    execution_id BIGINT NOT NULL COMMENT 'Control Plane 실행 번호. Hermes 내장 자식이면 등록한 부모 실행 번호',
    session_id VARCHAR(128) NOT NULL COMMENT 'Control Plane 루트 또는 등록된 Hermes 내장 자식 session',
    turn_key CHAR(64) NOT NULL COMMENT 'Hermes 턴 식별자의 SHA-256',
    sequence_no INT NOT NULL COMMENT '완료 응답 순번. 0은 종료 기록',
    expected_count INT NULL COMMENT '종료 기록에서만 채우는 턴의 완료 응답 수',
    PRIMARY KEY (quality_run_id, session_id, turn_key, sequence_no),
    CONSTRAINT fk_quality_model_call_run FOREIGN KEY (quality_run_id) REFERENCES quality_run (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '집계가 끝날 때까지 보관하는 응답 순번과 턴 종료 기록';
