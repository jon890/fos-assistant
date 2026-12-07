-- 작업 보드의 대기 열은 확인하지 않은 결과 모름 승인과 실행하지 못한 승인을 보인다(docs/features/agent/work-tree/design.md 의
-- 「옛 결과 모름 승인과 옛 실행하지 못한 승인」). 확인 칸이 생기기 전의 결과 모름 줄과 이 버전 전에 닫힌 실행하지 못한 줄은 대화 흐름에서 이미 닫혀
-- 사람이 확인할 자리가 없으므로 확인한 것으로 채운다.
-- 결과 모름 줄은 실행 시각으로 채운다. 확인 칸은 V20261201034135 가 더했다.
UPDATE connector_action
SET acknowledged_at = executed_at
WHERE status = 'UNKNOWN'
  AND acknowledged_at IS NULL
  AND executed_at IS NOT NULL
  AND executed_at < TIMESTAMP '2026-12-01 03:41:35';

-- 실행하지 못한 줄은 결정 시각과 같은 값으로 채운다. 완료 열은 확인 시각이 결정 시각보다 뒤인 줄만 실패로 담으므로 이 줄들은 완료 열에도 없다.
-- 옛 not_executable 은 정책 막음, 연결 미비, 원고 바뀜을 나누지 못해 실패로 보이면 원고 바뀜을 담지 않는다는 규칙과 어긋난다.
UPDATE connector_action
SET acknowledged_at = decided_at
WHERE status = 'REJECTED'
  AND acknowledged_at IS NULL
  AND decided_at IS NOT NULL
  AND error_code IN ('not_executable', 'hidden_args', 'connection_changed');
