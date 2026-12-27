-- 에이전트를 그룹에 공개하는 기능을 지웠다. 공개 범위 칸만 지우고 줄은 지우지 않는다.
-- 그룹에 공개했던 에이전트는 주인만 쓰는 에이전트로 남는다. 칸의 값은 되살릴 수 없다.
ALTER TABLE agent DROP COLUMN visibility;
