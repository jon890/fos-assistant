-- 아래 다섯 절의 글은 memory 의 instructions 줄이 갖는다(ADR-20261226 / instructions-in-db).
-- 그룹이 고친 글과 그 이력(같은 줄의 JSON)을 옮기지 않고 지운다. 되살릴 수 없다. 다른 절의 줄은 그대로 둔다.
DELETE FROM group_setting WHERE setting_key IN (
    'INSTRUCTION.MEMORY',
    'INSTRUCTION.PERSONAL_KNOWLEDGE',
    'INSTRUCTION.LINKED_RECORDS',
    'INSTRUCTION.NEXT_STEP_HABIT',
    'INSTRUCTION.WORK_WRAPUP');
