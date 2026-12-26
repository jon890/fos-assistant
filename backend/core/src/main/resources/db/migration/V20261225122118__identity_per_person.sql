-- 본인 정보를 사이트마다가 아니라 사람마다 한 줄(site = '*')로 둔다. 사이트마다 저장한 암호문은 옮기지 않고 지우며, 사용자가 한 번 다시 넣는다.
-- 사용자가 저장을 끈 사이트가 하나라도 있으면 새 줄도 끈 채로 만든다. 값은 넣지 않는다.
INSERT INTO browser_saved_login (user_id, site, login_host, status, enabled, saved_at, history, version, kind, cookie_clear_pending)
SELECT user_id, '*', '*', 'READY', FALSE, MAX(saved_at), '{"days":[],"attempts":[]}', 0, 'SIMPLE_AUTH', FALSE
FROM browser_saved_login
WHERE kind = 'SIMPLE_AUTH' AND enabled = FALSE
GROUP BY user_id;

-- 쿠키 삭제를 기다리는 줄은 값이 이미 비어 있고, 지우면 사용자가 끊은 사이트의 로그인이 남으므로 둔다.
DELETE FROM browser_saved_login WHERE kind = 'SIMPLE_AUTH' AND site <> '*' AND cookie_clear_pending = FALSE;
