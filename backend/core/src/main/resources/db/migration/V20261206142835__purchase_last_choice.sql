ALTER TABLE agent_execution ADD COLUMN last_choice BOOLEAN NOT NULL DEFAULT FALSE COMMENT '마지막 선택 방식으로 접수한 질문';
ALTER TABLE agent_execution ADD COLUMN external_read_at DATETIME(6) NULL COMMENT '실행 트리의 첫 외부 조회 시작 시각';
ALTER TABLE agent_execution ADD COLUMN purchase_registered BOOLEAN NOT NULL DEFAULT FALSE COMMENT '첫 구매 범위 등록을 마친 질문';
ALTER TABLE delegated_subtask ADD COLUMN purchase_question_id BIGINT NULL COMMENT '구매를 맡긴 최초 질문';
ALTER TABLE delegated_subtask ADD COLUMN purchase_scope VARCHAR(16) NULL COMMENT '사람이 처음 맡긴 범위 안에서 허용할 단계';
ALTER TABLE product_offer MODIFY COLUMN binding_id BIGINT NULL COMMENT '플러그인 바인딩, 일반 구매 카드는 없음';
ALTER TABLE product_offer ADD COLUMN last_choice BOOLEAN NOT NULL DEFAULT FALSE COMMENT '마지막 선택 방식으로 만든 카드';
