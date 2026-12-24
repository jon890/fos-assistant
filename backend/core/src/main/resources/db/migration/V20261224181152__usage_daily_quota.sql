-- 사용자마다의 하루 한도와, 실행이 그 한도에 드는지를 적는 칸을 더한다(docs/features/admin/usage-daily-quota/design.md 의 "저장").
-- 칸을 더하기만 한다. 이 칸이 생기기 전의 실행은 비어 있고 오늘 금액에 세지 않는다.
ALTER TABLE agent_execution
    ADD COLUMN quota_scope VARCHAR(16) NULL COMMENT '하루 한도의 어느 쪽에 드는 실행인가. SHARED, EVALUATION, PERSONAL. 시작할 때 한 번 적는다. 칸이 생기기 전이나 모델을 정하지 못하고 끝난 실행은 비어 있고 세지 않는다';

ALTER TABLE app_user
    ADD COLUMN daily_quota_micros BIGINT NULL COMMENT '관리자가 정한 공용 계정의 하루 한도. 백만분의 1달러 단위. 비면 서버 설정의 기본값을 쓴다';

ALTER TABLE task
    ADD COLUMN evaluation BOOLEAN NOT NULL DEFAULT FALSE COMMENT '품질 평가가 만들어 발화하는 작업인가. 참이면 그 실행을 하루 한도에서 뺀다';

ALTER TABLE delegated_subtask
    ADD COLUMN quota_scope VARCHAR(16) NULL COMMENT '일을 받을 때 정한 하루 한도 구분. 품질 평가에서 나온 일만 EVALUATION 이고 그 밖에는 비어 있다';
