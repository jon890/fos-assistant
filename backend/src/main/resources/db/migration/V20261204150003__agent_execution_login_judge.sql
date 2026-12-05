-- 로그인 판단 실행(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」)을 실행 줄에 표시하고, 그 session 의 Hermes 기록을 지운 때를 적는다.
-- 도구 판정은 이 표시가 있는 session 의 도구 호출을 실행 줄의 상태와 상관없이 거절한다. 뜻은 backend/docs/data-schema.md 의 「agent_execution」 이 갖는다. 새 테이블을 만들지 않는다.
ALTER TABLE agent_execution ADD COLUMN login_judge BOOLEAN NOT NULL DEFAULT FALSE COMMENT '로그인 화면 판단 실행인가. 줄을 만든 뒤 Hermes 에 보내기 전에 참으로 적고 바꾸지 않는다';
ALTER TABLE agent_execution ADD COLUMN judge_purged_at DATETIME(6) NULL COMMENT '판단 실행의 Hermes session 과 기록 파일, 요청 덤프를 지운 때. 판단 실행이 아니거나 아직 지우지 못했으면 NULL';
-- 끝났는데 아직 지우지 못한 판단 실행 줄을 점검이 찾는다.
CREATE INDEX idx_agent_execution_judge_purge ON agent_execution (login_judge, judge_purged_at);
