-- 예약 작업 지우기, 연결 붙이기, 원고 임시저장은 이제 승인 카드 없이 바로 한다(ADR-20261203 / money-only-approval).
-- 배포 때 기다리던 카드는 실행할 길이 없으므로 기한을 당긴다. 만료 정리가 줄을 닫고 사용자에게 알린다.
UPDATE connector_action
SET expires_at = created_at
WHERE status = 'PENDING'
  AND ((connector_id = 'fos-assistant' AND tool_name IN ('task_delete', 'connector_attach'))
    OR hermes_tool = 'fos_content_draft_save');
