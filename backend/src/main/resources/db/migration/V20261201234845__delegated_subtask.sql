-- 비서가 일 하나를 나눠 맡긴 하위 작업 한 줄이다(docs/features/agent/multi-task-card/design.md 의 「하위 작업 줄」).
-- 일(카드)의 값은 같은 일의 줄마다 적는다. 칸의 뜻은 backend/docs/data-schema.md 의 「delegated_subtask」 가 갖는다.
-- 외래 키를 두지 않는다. 지우는 길은 대화 정리가 갖는다.
CREATE TABLE delegated_subtask (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '하위 작업 번호',
    work_id BIGINT NOT NULL COMMENT '일 번호. 그 일의 첫 줄 id. 첫 줄은 같은 트랜잭션에서 저장 직후 적는다',
    seq INT NOT NULL COMMENT '일 안의 순번. 0 부터',
    create_key VARCHAR(128) NOT NULL COMMENT '만든 요청의 키와 순번. 같은 요청이 다시 오면 같은 일을 돌려준다',
    user_id BIGINT NOT NULL COMMENT '일의 주인',
    conversation_id BIGINT NOT NULL COMMENT '일을 맡긴 대화',
    origin_execution_id BIGINT NULL COMMENT '일을 맡긴 답의 실행. 사람이 / 로 맡긴 일은 NULL',
    question_message_id BIGINT NULL COMMENT '사람이 / 로 맡긴 일의 질문 메시지. 그 밖은 NULL',
    agent_id BIGINT NOT NULL COMMENT '맡은 에이전트',
    name_text VARCHAR(1024) NOT NULL COMMENT '줄 이름. text_key_id 가 있으면 암호문',
    task_text MEDIUMTEXT NOT NULL COMMENT '맡은 에이전트에게 줄 지시. text_key_id 가 있으면 암호문',
    text_key_id BIGINT NULL COMMENT 'name_text 와 task_text 암호화에 쓴 사용자 데이터 key 번호. NULL 이면 두 칸은 평문',
    depends_on VARCHAR(1024) NOT NULL COMMENT '먼저 SUCCEEDED 가 되어야 하는 같은 일의 하위 작업 번호 JSON 배열',
    status VARCHAR(16) NOT NULL COMMENT 'WAITING 차례 대기, RUNNING 실행 중, PAUSED 사람 손 대기, BROWSER_WAIT 브라우저 차례 대기, SUCCEEDED, FAILED, SKIPPED 앞 작업 실패로 하지 않음, STOPPED 그만둠',
    queued_at DATETIME(6) NOT NULL COMMENT '처음 줄 선 시각',
    resumed_at DATETIME(6) NULL COMMENT '다시 줄 선 시각. 있으면 queued_at 보다 먼저 시작한다',
    paused_at DATETIME(6) NULL COMMENT 'PAUSED 나 BROWSER_WAIT 가 된 시각',
    current_execution_id BIGINT NULL COMMENT '지금(마지막) 실행',
    result_execution_id BIGINT NULL COMMENT '결과로 쓰는 실행. SUCCEEDED 일 때만',
    runtime_session_id VARCHAR(128) NOT NULL COMMENT 'Hermes 에 보낼 session. 압축으로 바뀔 수 있다',
    correlation_session_id VARCHAR(128) NOT NULL COMMENT '실행 줄에 적는 루트 session. 바뀌지 않는다',
    work_stopped_at DATETIME(6) NULL COMMENT '일 전체를 그만둔 시각. 같은 일의 모든 줄에 적는다',
    work_finished_at DATETIME(6) NULL COMMENT '일의 모든 줄이 끝나 마무리한 시각. 같은 일의 모든 줄에 적는다',
    created_at DATETIME(6) NOT NULL COMMENT '줄을 저장한 시각',
    updated_at DATETIME(6) NOT NULL COMMENT '상태를 마지막으로 바꾼 시각',
    ended_at DATETIME(6) NULL COMMENT '끝 상태가 된 시각',
    PRIMARY KEY (id),
    UNIQUE KEY uk_delegated_subtask_create_key (create_key),
    KEY idx_delegated_subtask_work (work_id, seq),
    KEY idx_delegated_subtask_queue (user_id, status, resumed_at, queued_at),
    KEY idx_delegated_subtask_conversation (conversation_id, work_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '일 하나를 나눈 하위 작업. 일의 값은 같은 일의 줄마다 적는다';

ALTER TABLE agent_execution ADD COLUMN subtask_id BIGINT NULL COMMENT '이 실행이 속한 하위 작업(delegated_subtask.id). 하위 작업 자신과 그 아래 실행에 적는다. 그 밖은 NULL';
CREATE INDEX idx_agent_execution_subtask ON agent_execution (subtask_id);

ALTER TABLE result_delivery ADD COLUMN work_id BIGINT NULL COMMENT '이 묶음이 결과 답을 전하는 일(delegated_subtask.work_id). 일이 아닌 묶음은 NULL';
CREATE INDEX idx_result_delivery_work ON result_delivery (work_id);
