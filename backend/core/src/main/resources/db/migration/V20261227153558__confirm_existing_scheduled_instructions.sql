-- 대화로 만든 옛 예약은 사용자가 정한 때만 있고 근거로 삼을 사용자의 글이 없어, 화면에서 정한 예약과 구별하지 못한다.
-- 둘 다 닫고 확인을 기다리게 한다. 사용자가 작업 화면에서 "이대로 하기" 를 누르거나 지시를 고치면 다시 열린다
-- (docs/features/proactive/scheduled-write-permission/design.md 의 "사용자가 정한 지시").
UPDATE task
SET user_instructed_at = NULL, instruction_unconfirmed = TRUE
WHERE kind = 'TURN' AND user_instructed_at IS NOT NULL AND request_message_ids IS NULL;
