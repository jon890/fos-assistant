-- 공통 지침의 절별 줄(INSTRUCTION.<열쇠>)이 최근 20 버전의 본문을 담아 TEXT(65,535바이트)를 넘을 수 있어 넓힌다.
-- MODIFY COLUMN 은 다시 적지 않은 속성을 지우므로 NOT NULL 과 V20261031171503 의 COMMENT 를 그대로 다시 적는다.
ALTER TABLE group_setting MODIFY COLUMN setting_value MEDIUMTEXT NOT NULL COMMENT '설정 JSON 문자열. 형식과 버전은 Control Plane 이 저장할 때 검사한다';
