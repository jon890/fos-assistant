-- 배포 때 있던 사용자마다 한 번 개인 지식 문서 초안을 제안하는 처음 채우기의 작업 상태다(ADR-20261203 / personal-knowledge).
-- 사용자와 수명이 다른 일회성 상태라 app_user 의 컬럼으로 두지 않는다. 모든 줄이 끝나면 지운다. 칸의 뜻은 backend/docs/data-schema.md 가 갖는다.
CREATE TABLE knowledge_seed (
    user_id BIGINT NOT NULL COMMENT '대상 사용자. 사용자 줄을 지우면 함께 지워진다',
    state VARCHAR(16) NOT NULL COMMENT 'PENDING 은 기다림, RUNNING 은 도는 중, DONE 은 끝남, SKIPPED 는 기본 비서가 없거나 꺼져 돌리지 않음, FAILED 는 시도 상한을 넘김',
    attempts INT NOT NULL DEFAULT 0 COMMENT '실패하거나 멈춘 시도 수',
    proactive_check_id BIGINT NULL COMMENT '마지막으로 연 살펴보기 줄의 proactive_check.id. 외래 키를 두지 않는다',
    updated_at DATETIME(6) NOT NULL COMMENT '상태를 마지막으로 바꾼 시각(UTC)',
    PRIMARY KEY (user_id),
    KEY idx_knowledge_seed_state (state),
    CONSTRAINT fk_knowledge_seed_user FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '개인 지식 처음 채우기의 사용자별 작업 상태';

