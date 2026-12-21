-- 하위 작업이 실패하거나 목표를 이루지 못했다고 보고했을 때 까닭을 주고 다시 한 횟수다
-- (docs/features/agent/multi-task-card/design.md 의 「실패한 하위 작업 다시 하기」).
-- 사람의 고침으로 처음 시작처럼 다시 줄 서면 0 으로 되돌린다.
ALTER TABLE delegated_subtask
    ADD COLUMN retry_count INT NOT NULL DEFAULT 0 COMMENT '실패 까닭을 받아 다시 한 횟수. 고침으로 다시 줄 서면 0 으로 되돌린다';
