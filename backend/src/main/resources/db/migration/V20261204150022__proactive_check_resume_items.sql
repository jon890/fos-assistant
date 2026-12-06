-- 아침 브리핑이 짚은 멈춘 일의 번호와 열쇠다(resume-yesterday 설계 "짚은 일 기록"). 브리핑 줄에만 있고 전용 UPDATE 로만 적는다.
ALTER TABLE proactive_check ADD COLUMN resume_items JSON NULL COMMENT '아침 브리핑이 짚은 멈춘 일의 번호와 열쇠. 브리핑 줄에만 차고 전용 UPDATE 로만 적는다';
