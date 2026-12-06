-- 묶음 평가와 시나리오가 설치 전체에서 함께 쓰는 실행 슬롯이다(backend/docs/adr/ADR-20261203-quality-run-slot.md).
-- 점유한 줄에만 값을 넣고 나머지는 NULL 이다. 기존 줄은 모두 NULL 이라 유일 제약과 충돌하지 않는다.
ALTER TABLE quality_run
    ADD COLUMN run_slot VARCHAR(16) NULL COMMENT '실행 슬롯을 쥔 줄의 슬롯 이름. 비우기를 끝내거나 격리하면 비운다';
ALTER TABLE quality_run ADD CONSTRAINT uk_quality_run_run_slot UNIQUE (run_slot);
