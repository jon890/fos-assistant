-- 사용자가 없을 때 돌아 바깥 서비스를 보기만 하는 실행인지 적는다. 실행을 시작할 때 앞 실행의 값을 물려받는다.
-- 이 칸이 생기기 전의 실행은 비워 둔다. 그 실행은 트리 루트의 무인 표시로 정한다.
ALTER TABLE agent_execution
    ADD COLUMN view_only BOOLEAN NULL COMMENT '바깥 서비스를 보기만 하는 실행인가. 비어 있으면 트리 루트의 unattended 로 정한다';
