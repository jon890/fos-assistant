-- 제안 카드가 까닭과 비서가 할 일을 보이고 바로 시작하게 바뀌었다. 그 글이 없는 옛 제안은 옮기지 않고 만료시켜 화면에서 뺀다.
-- 만든 시각으로 만료시켜 데이터베이스의 시간대와 상관없이 이미 지난 시각이 된다. 열린 줄 표시도 비워 같은 제목의 새 제안을 막지 않는다.
UPDATE follow_up SET expires_at = created_at, open_marker = NULL WHERE status = 'PROPOSED';
