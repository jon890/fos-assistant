-- 평가 문항의 원본을 평가 DB 에 둔다. 묶음과 문항을 한 표에 두고 고친 글은 버전으로 남긴다
-- (docs/features/admin/admin-eval-service/design.md 의 「문항의 저장과 개발 PR」).
CREATE TABLE eval_definition (
    id              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '묶음이나 문항의 내부 번호',
    kind            VARCHAR(16)  NOT NULL COMMENT '종류. BUNDLE 묶음, QUESTION 문항',
    bundle_key      VARCHAR(100) NOT NULL COMMENT '묶음의 식별자',
    question_key    VARCHAR(100) NOT NULL COMMENT '묶음 안 문항의 식별자. 묶음 줄은 빈 글자다',
    position        INT          NOT NULL COMMENT '묶음 안에서 도는 순서. 0 부터다. 묶음 줄은 0 이다',
    state           VARCHAR(16)  NOT NULL COMMENT 'ACTIVE 는 평가가 고르는 것, RESTING 은 쉬는 것',
    local_only      BOOLEAN      NOT NULL COMMENT '참이면 로컬에서만 돌고 이 서버의 평가는 고르지 않는다',
    current_version INT          NOT NULL COMMENT '지금 쓰는 글의 버전(eval_definition_version.version)',
    applied_rev     INT          NULL COMMENT '마지막으로 반영한 저장소 파일의 rev. 화면에서만 만들었으면 비운다',
    applied_hash    CHAR(64)     NULL COMMENT '마지막으로 반영한 저장소 파일 글의 해시. 지금 글의 해시와 다르면 화면에서 고친 것이다',
    pending_body    JSON         NULL COMMENT '화면에서 고친 글과 겹쳐 기다리는 저장소 파일의 글. 없으면 비운다',
    pending_rev     INT          NULL COMMENT '기다리는 글의 rev. 없으면 비운다',
    PRIMARY KEY (id),
    CONSTRAINT uk_eval_definition_key UNIQUE (bundle_key, question_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '평가 묶음이나 문항 하나의 지금 상태. 지우지 않고 쉬게 한다';

CREATE TABLE eval_definition_version (
    id            BIGINT      NOT NULL AUTO_INCREMENT COMMENT '버전의 내부 번호',
    definition_id BIGINT      NOT NULL COMMENT '묶음이나 문항(eval_definition.id)',
    version       INT         NOT NULL COMMENT '그 묶음이나 문항 안의 버전. 1 부터다',
    body          JSON        NOT NULL COMMENT '글 전체. 저장소 파일의 rev 와 로컬 시나리오는 담지 않는다',
    body_hash     CHAR(64)    NOT NULL COMMENT '칸의 순서와 빈칸을 없앤 글의 SHA-256',
    reason        VARCHAR(16) NOT NULL COMMENT '생긴 까닭. SEED 빈 DB 채우기, DEPLOY 개발 PR, EDIT 화면에서 고침, RESTORE 되돌리기',
    restored_from INT         NULL COMMENT '되돌린 버전. 되돌리기가 아니면 비운다',
    author        VARCHAR(36) NULL COMMENT '고친 사람의 공개 번호. 저장소 파일에서 왔으면 비운다',
    created_at    DATETIME(6) NOT NULL COMMENT '생긴 시각(UTC)',
    PRIMARY KEY (id),
    CONSTRAINT uk_eval_definition_version UNIQUE (definition_id, version),
    CONSTRAINT fk_eval_definition_version_definition FOREIGN KEY (definition_id) REFERENCES eval_definition (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '평가 묶음과 문항을 고친 기록. 지우지 않는다';
