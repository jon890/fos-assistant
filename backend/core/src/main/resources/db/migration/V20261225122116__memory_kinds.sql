-- 커리어 문서의 종류다(docs/features/memory/career-doc-types/design.md 의 「저장」). 이미 있는 줄은 종류 없음(NULL)이고 옮기거나 지우는 값이 없다.
ALTER TABLE memory
    ADD COLUMN kinds JSON NULL COMMENT '커리어 문서의 종류 key 배열. 정해진 순서로 겹치지 않게 적고 종류가 없으면 NULL 이다';
