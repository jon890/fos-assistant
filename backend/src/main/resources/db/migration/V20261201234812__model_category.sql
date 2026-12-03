ALTER TABLE conversation ADD COLUMN model_category VARCHAR(64) NULL COMMENT '대화가 고른 모델 범주. 비면 공용 범주이고 아니면 provider 선언 id';
ALTER TABLE app_user ADD COLUMN model_default_category VARCHAR(64) NULL COMMENT '사용자가 마지막으로 고른 모델 범주. 비면 공용 범주';
