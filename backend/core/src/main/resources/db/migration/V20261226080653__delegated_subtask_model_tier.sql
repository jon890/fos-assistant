-- 비서가 하위 작업을 맡기며 고른 모델 단계를 적는다. 이미 있는 줄은 고르지 않은 것(NULL)이고 부모 실행을 따른다.
ALTER TABLE delegated_subtask
    ADD COLUMN model_tier VARCHAR(16) NULL COMMENT '비서가 맡기며 고른 모델 단계(INSTANT, MEDIUM, HIGH, EXTRA_HIGH, PRO). 다시 시도와 이어 가기도 이 단계로 돈다. NULL 이면 맡긴 실행의 단계를 따른다';
