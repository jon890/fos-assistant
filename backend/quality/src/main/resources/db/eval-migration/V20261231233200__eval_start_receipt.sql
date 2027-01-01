-- 시작 응답을 놓쳐도 그 요청이 고른 실행을 조회한다. 평가 실행과 같은 트랜잭션에서 적는다.
CREATE TABLE eval_start_receipt (
    group_id          BIGINT     NOT NULL COMMENT '시작을 요청한 관리자 그룹',
    admin_id          BIGINT     NOT NULL COMMENT '시작을 요청한 관리자 내부 번호',
    request_id        CHAR(36)   NOT NULL COMMENT '시작 전에 만든 요청 번호',
    fingerprint       CHAR(64)   NOT NULL COMMENT '같은 번호로 다른 요청을 보내지 않도록 시작 조건의 지문',
    run_id            BIGINT     NOT NULL COMMENT '이 요청이 접수한 평가 번호',
    PRIMARY KEY (group_id, admin_id, request_id),
    CONSTRAINT fk_eval_start_receipt_run FOREIGN KEY (run_id) REFERENCES eval_run (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '관리자의 평가 시작 접수 기록. 실행을 다시 돌리지 않고 읽는다';
