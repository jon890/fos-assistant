-- 기억 지우기는 승인 카드 없이 한다. 승인을 기다리던 지우기 카드는 만료로 닫는다. 지난 카드는 정책이 남아 카드로 보인다
UPDATE connector_action
SET expires_at = created_at
WHERE connector_id = 'fos-assistant' AND tool_name = 'memory_forget' AND status = 'PENDING';
