-- 금액을 무엇으로 셌는지 적는다. 늦게 온 모델 왕복이 금액을 다시 셀 때 앞의 근거를 본다.
-- 이 칸이 생기기 전에 끝난 실행은 비워 두고 다시 계산하지 않는다.
ALTER TABLE agent_execution
    ADD COLUMN cost_basis VARCHAR(20) NULL COMMENT '금액을 센 근거. TOTAL_USAGE, COMPLETE_CALLS, PARTIAL_CALLS, NO_USAGE. 도는 중이거나 칸이 생기기 전에 끝난 실행은 비어 있다';
