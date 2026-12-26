-- 평가 DB 의 첫 표다. 비서 DB 와 이름과 계정이 다르고 두 DB 사이에 외래 키를 두지 않는다
-- (docs/features/admin/admin-eval-service/design.md 의 「평가 DB」).
CREATE TABLE eval_run (
    id                   BIGINT       NOT NULL AUTO_INCREMENT COMMENT '평가 한 번의 내부 번호. 최근 순과 쪽 나누기에 쓴다',
    public_id            BINARY(16)   NOT NULL COMMENT '화면과 API, 대화 session 이 쓰는 공개 번호',
    source               VARCHAR(16)  NOT NULL COMMENT '결과가 온 곳. OPERATIONS 는 이 서버가 돌린 것, LOCAL 은 개발자가 올린 것',
    external_key         CHAR(36)     NOT NULL COMMENT '온 곳에서 이 실행을 가리키는 번호. OPERATIONS 는 public_id 와 같다',
    group_id             BIGINT       NOT NULL COMMENT '비서의 그룹 번호',
    kind                 VARCHAR(32)  NOT NULL COMMENT '종류. EVAL 묶음 평가, SCENARIO 시나리오, DEPLOY_CHECK 배포 뒤 확인',
    trigger_type         VARCHAR(32)  NOT NULL COMMENT '시작 계기. PIPELINE 은 배포 파이프라인, ADMIN 은 관리자',
    status               VARCHAR(16)  NOT NULL COMMENT 'RUNNING, PASSED, FAILED. 끝난 줄은 다시 바뀌지 않는다',
    run_slot             VARCHAR(16)  NULL COMMENT '실행 슬롯을 쥔 줄의 슬롯 이름. 비우기를 끝내거나 격리하면 비운다',
    commit_sha           CHAR(40)     NULL COMMENT '평가가 돈 코드의 커밋. 모르면 비운다',
    tier                 VARCHAR(16)  NULL COMMENT '평가가 쓴 모델 단계. 모델을 정했거나 평가가 아니면 비운다',
    planned_provider     VARCHAR(100) NULL COMMENT '평가가 정한 모델의 제공자. 정하지 않았으면 비운다',
    planned_model        VARCHAR(200) NULL COMMENT '평가가 정한 모델. 정하지 않았으면 비운다',
    started_at           DATETIME(6)  NOT NULL COMMENT '시작한 시각(UTC)',
    finished_at          DATETIME(6)  NULL COMMENT '끝난 시각(UTC). 도는 동안 비어 있다',
    deadline_at          DATETIME(6)  NULL COMMENT '실행 마감(UTC). 지나도 RUNNING 이면 끊긴 실행으로 보고 끝낸다',
    elapsed_ms           BIGINT       NULL COMMENT '걸린 시간(밀리초). 끝날 때 채운다',
    item_count           INT          NOT NULL COMMENT '돈 문항이나 단계, 기능의 수',
    model_call_count     INT          NOT NULL COMMENT '모델 호출 수. 끝낼 때 비서가 센 수를 한 번 받아 적는다',
    model_calls_complete BOOLEAN      NULL COMMENT '참이면 모델 호출을 모두 셌다. 거짓이면 세는 중이거나 덜 셌다. 배포 뒤 확인은 비운다',
    result_json          JSON         NOT NULL COMMENT '실행 전체의 결과. 묶음 합계와 정리 상태, 시나리오 단계, 확인 기능이다. 평가의 문항은 eval_item 이 갖는다. 질문과 답 본문은 담지 않는다',
    created_at           DATETIME(6)  NOT NULL COMMENT '줄을 처음 넣은 시각(UTC)',
    PRIMARY KEY (id),
    CONSTRAINT uk_eval_run_public_id UNIQUE (public_id),
    CONSTRAINT uk_eval_run_source_key UNIQUE (source, external_key),
    CONSTRAINT uk_eval_run_run_slot UNIQUE (run_slot)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '평가, 시나리오, 배포 뒤 확인 한 번의 기록. 지우지 않는다';

CREATE INDEX ix_eval_run_group_kind_started ON eval_run (group_id, kind, started_at);

CREATE TABLE eval_item (
    id                 BIGINT       NOT NULL AUTO_INCREMENT COMMENT '문항 결과의 내부 번호. 문항을 시작한 순서다',
    run_id             BIGINT       NOT NULL COMMENT '평가 번호(eval_run.id)',
    bundle_key         VARCHAR(100) NOT NULL COMMENT '묶음의 식별자',
    question_key       VARCHAR(100) NOT NULL COMMENT '묶음 안 문항의 식별자',
    attempt            INT          NOT NULL COMMENT '같은 실행에서 그 문항을 돌린 회차. 1 부터다',
    definition_version INT          NULL COMMENT '돈 문항 글의 버전. 모르면 비운다',
    status             VARCHAR(16)  NOT NULL COMMENT 'RUNNING, PASSED, FAILED, TIMED_OUT, SKIPPED',
    reason_code        VARCHAR(64)  NULL COMMENT '통과하지 못한 까닭의 코드',
    cause              VARCHAR(32)  NULL COMMENT '까닭의 나눔. 비서의 답, 평가 환경, 시간 초과, 확인 필요를 가른다',
    rule               VARCHAR(100) NULL COMMENT '처음 어긴 규칙의 이름',
    stopped_turn       INT          NULL COMMENT '멈춘 차례의 번호. 1 부터다',
    elapsed_ms         BIGINT       NOT NULL COMMENT '답을 받을 때까지 걸린 시간(밀리초)',
    input_tokens       BIGINT       NULL COMMENT '문항이 쓴 입력 토큰. 세지 못했으면 비운다',
    output_tokens      BIGINT       NULL COMMENT '문항이 쓴 출력 토큰. 세지 못했으면 비운다',
    cost_micros        BIGINT       NULL COMMENT '문항이 쓴 금액(백만분의 1 단위). 모르면 비운다',
    currency           VARCHAR(8)   NULL COMMENT '금액의 통화. 금액이 없으면 비운다',
    detail             JSON         NOT NULL COMMENT '문항 결과의 원본. 차례, 모델별 비용, 대화 번호, 만든 것의 목록이 든다. 앞의 칸은 여기서 뽑은 값이다. 질문과 답 본문은 담지 않는다',
    PRIMARY KEY (id),
    CONSTRAINT uk_eval_item_run_question UNIQUE (run_id, bundle_key, question_key, attempt),
    CONSTRAINT fk_eval_item_run FOREIGN KEY (run_id) REFERENCES eval_run (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '평가 안의 문항 하나를 한 번 돌린 결과. 지우지 않는다';
