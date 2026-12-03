-- 사용자 비밀값 보관 PR2: 단추 연결을 연결 값 옮기기의 대상으로 다시 연다.
-- 옮기기는 Hermes 쪽 OAuth 파일의 refresh token 을 암호문의 oauth 칸으로 옮기고 대조한 뒤 그 파일을 지운다.
-- 직접 입력 연결은 PR1 이 이미 옮겼고 Hermes 쪽에 새로 지울 것이 없어 다시 열지 않는다.
UPDATE connector_connection SET vault_stored = TRUE WHERE status <> 'DISCONNECTED' AND fields LIKE '%"method":"oauth"%';
