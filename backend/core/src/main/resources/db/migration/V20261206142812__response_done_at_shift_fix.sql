-- 응답 시간의 완료 시각이 9시간 늦게 저장된 줄을 바로잡는다.
-- 서비스 시간대(Asia/Seoul) JVM 에서 응답 시간 쪽 native 조회가 시각을 UTC 로 잘못 읽어, 9시간 늦게 읽은 답 저장 시각과 끝난 시각을
-- response_done_at 에 다시 저장했다. 읽는 쪽은 SqlInstants 에서 고쳤고, 이 파일은 이미 저장된 줄만 당긴다.
-- 고르는 조건: 같은 실행의 시작 시각보다 완료 시각이 8시간 넘게 늦은 줄이다. 잘못 저장된 줄은 모두 시작보다 9시간 넘게 늦고,
-- 맞게 저장된 줄은 이 조건에 걸리지 않는다. 지난 평가 결과 JSON 의 완료 시간은 고치지 않는다.
-- 되돌리기: 적용 전 백업에서 이 조건에 걸린 줄의 response_done_at 을 되살린다.
UPDATE agent_execution
   SET response_done_at = TIMESTAMPADD(HOUR, -9, response_done_at)
 WHERE response_done_at IS NOT NULL
   AND response_started_at IS NOT NULL
   AND response_done_at > TIMESTAMPADD(HOUR, 8, response_started_at);
