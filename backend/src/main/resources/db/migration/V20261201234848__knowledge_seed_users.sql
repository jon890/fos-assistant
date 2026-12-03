-- 처음 채우기 대상 줄을 넣는다. 표는 V20261201234847 이 만들었다.
-- 배포 때(이 마이그레이션이 도는 때) 있는 사용자만 대상이다. 평가 전용 사용자의 기억은 바꾸지 않는다(설계 DECISION8).
INSERT INTO knowledge_seed (user_id, state, attempts, updated_at)
SELECT id, 'PENDING', 0, CURRENT_TIMESTAMP(6) FROM app_user WHERE evaluation = FALSE;
