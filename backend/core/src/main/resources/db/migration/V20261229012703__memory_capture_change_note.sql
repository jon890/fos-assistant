-- 비서가 기억을 고치며 쓴 "바뀐 점 한 줄" 이다. 대화의 고친 줄에 보인다. 그 전의 기록과 설명 없이 고친 기록은 비어 있다.
ALTER TABLE memory_capture
    ADD COLUMN change_note VARCHAR(1024) NULL COMMENT '비서가 쓴 바뀐 점 한 줄이다. 기억이 암호문이면 그 기억의 데이터 key 로 봉인한다. 고친 기록만 갖고, 고치기 전 버전의 값을 지울 때 함께 비운다.';
