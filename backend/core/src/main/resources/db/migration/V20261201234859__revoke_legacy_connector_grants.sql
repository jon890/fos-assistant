-- 카드 없이 실행하는 도구에 남은 허락을 거둔다.
UPDATE connector_action
SET grant_revoked_at = CURRENT_TIMESTAMP(6)
WHERE grant_scope IS NOT NULL AND grant_revoked_at IS NULL;
