-- 제안 카드가 까닭과 비서가 할 일을 보이고 바로 시작하게 바뀌었다. 그 글이 없는 옛 제안은 옮기지 않고 만료시켜 화면에서 뺀다.
-- 만든 시각으로 만료시켜 데이터베이스의 시간대와 상관없이 이미 지난 시각이 된다. 열린 줄 표시도 비워 같은 제목의 새 제안을 막지 않는다.
UPDATE follow_up SET expires_at = created_at, open_marker = NULL WHERE status = 'PROPOSED';

-- 이미 받아들였거나 끝난 옛 살펴보기 제안의 본문도 비운다. 본문의 모양과 암호문의 묶음 글이 바뀌어 새 코드가 읽지 못하고, 읽을 때마다 복호화 실패 경고가 남기 때문이다.
-- 옛 제안에만 dedupe_key 가 있어 예약 작업의 시작 글이 붙은 할 일은 그대로다. 할 일의 제목과 기한, 상태는 바꾸지 않는다.
UPDATE follow_up SET detail_json = NULL, detail_key_id = NULL WHERE dedupe_key IS NOT NULL;
