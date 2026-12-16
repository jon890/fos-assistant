-- 하루 정리 실행이 읽고 쓰는 collection 집합이다. 사용자마다 한 실행이 기본 비서가 받는 영역 전부를 본다(ADR-20261214 / memory-organize-all-areas).
-- 실행을 열 때 채우고 바꾸지 않는다. 이미 있는 줄과 다른 계기는 NULL 이고, 그 줄은 target_collection 하나로 읽는다.
ALTER TABLE proactive_check ADD COLUMN target_collections JSON NULL COMMENT '하루 정리 실행의 collection 집합(JSON 배열). 배포 전 줄과 다른 계기는 NULL';
