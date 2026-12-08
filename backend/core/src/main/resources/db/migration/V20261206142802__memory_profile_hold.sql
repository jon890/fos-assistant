-- 기억 하나를 사용자 프로필 칸별 조각으로 나눈 결과(가림)를 그 기억 줄의 칸으로 둔다. 새 테이블을 만들지 않는다.
-- 칸의 뜻과 쓰는 규칙은 backend/docs/data-schema.md 의 「memory」 와 docs/features/memory/user-profile/design.md 의 「처음 나누기(PR2)」, 「가린 글로 읽기(PR2)」 가 갖는다.
ALTER TABLE memory ADD COLUMN profile_hold TEXT NULL COMMENT '프로필 칸 조각과 나머지 조각으로 나눈 결과 JSON(version 1). 기억의 데이터 key 로 암호화한다. KEK 가 없는 설치와 평문 기억은 평문이다. 가림이 없으면 NULL. 운영 조회 계정에 주지 않는다';
