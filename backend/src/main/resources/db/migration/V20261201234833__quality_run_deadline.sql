-- 묶음 평가와 시나리오 실행의 마감이다(docs/features/admin/scenario-checks/design.md 의 「실패와 일관성」).
-- 마감이 지난 채 RUNNING 으로 남은 줄은 다음 시작과 하루 정리가 끝내고 실행 슬롯을 놓는다. 옛 줄과 배포 뒤 확인은 NULL 이라 마감 없이 둔다.
ALTER TABLE quality_run
    ADD COLUMN deadline_at DATETIME(6) NULL COMMENT '실행 마감. 지나도 RUNNING 이면 끊긴 실행으로 보고 끝낸다';
