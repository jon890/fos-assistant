-- 지금 계정으로 연결한 때다. 앞 계정으로 부른 도구의 늦은 성공을 새 계정의 마지막 사용으로 적지 않는 경계다. 기존 연결은 알 수 없어 비워 둔다.
ALTER TABLE connector_connection
    ADD COLUMN account_since DATETIME(6) NULL COMMENT '지금 계정의 값을 저장한 연결 개정(UTC). 같은 계정의 토큰 갱신은 바꾸지 않는다. 이 칸을 더하기 전의 연결이나 아직 값을 저장하지 않은 연결은 NULL';
