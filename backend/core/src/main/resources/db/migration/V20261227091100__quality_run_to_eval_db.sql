-- 평가, 시나리오, 배포 뒤 확인의 기록은 평가 DB 로 옮겼다(docs/features/admin/admin-eval-service/design.md 의 「평가 DB」).
-- 지난 기록은 옮기지 않는다. 호출 순번은 평가가 도는 동안만 두는 값이라 표를 새로 만든다.
DROP TABLE quality_model_call;
DROP TABLE quality_run;

CREATE TABLE quality_model_call (
    run_public_id  BINARY(16)   NOT NULL COMMENT '평가 DB 의 평가 공개 번호. 다른 DB 라 외래 키를 두지 않는다',
    execution_id   BIGINT       NOT NULL COMMENT 'Control Plane 실행 번호. Hermes 내장 자식이면 등록한 부모 실행 번호',
    session_id     VARCHAR(128) NOT NULL COMMENT 'Control Plane 루트 또는 등록된 Hermes 내장 자식 session',
    turn_key       CHAR(64)     NOT NULL COMMENT 'Hermes 턴 식별자의 SHA-256',
    sequence_no    INT          NOT NULL COMMENT '완료 응답 순번. 0은 종료 기록',
    expected_count INT          NULL COMMENT '종료 기록에서만 채우는 턴의 완료 응답 수',
    PRIMARY KEY (run_public_id, session_id, turn_key, sequence_no)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '집계가 끝날 때까지 보관하는 응답 순번과 턴 종료 기록';
