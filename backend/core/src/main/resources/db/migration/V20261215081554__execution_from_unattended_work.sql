-- 사람이 시작하지 않은 일에서 나온 실행인지 적는다. 실행을 시작할 때 앞 실행의 값을 물려받는다.
-- 이 칸이 생기기 전의 실행은 비워 둔다. 그 실행은 무인 표시와 트리 루트로 정한다.
ALTER TABLE agent_execution
    ADD COLUMN from_unattended_work BOOLEAN NULL COMMENT '사람이 시작하지 않은 일에서 나온 실행인가. 비어 있으면 unattended 와 트리 루트로 정한다';
