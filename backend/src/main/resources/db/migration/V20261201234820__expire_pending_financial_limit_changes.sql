UPDATE connector_action
SET expires_at = created_at
WHERE limit_kind IS NOT NULL AND status = 'PENDING';
