-- 그룹 기억을 없앤다(사용자 결정 2026-12-27). 남은 그룹 기억과 그 변경 기록, 그것만 암호화하던 그룹 데이터 key 를 지운다. 되살릴 수 없다.
-- 개인 기억과 공용 작업 지식, 비서 지시문의 줄은 건드리지 않는다.
DELETE FROM memory_revision WHERE scope = 'GROUP';

DELETE FROM memory WHERE scope = 'GROUP';

DELETE FROM user_data_key WHERE group_id IS NOT NULL;
