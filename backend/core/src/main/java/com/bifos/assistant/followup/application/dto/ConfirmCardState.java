package com.bifos.assistant.followup.application.dto;

/**
 * 확인 카드의 상태다. 할 일 상태가 앞선다. 표는 {@code docs/features/proactive/follow-up-confirm-card/design.md} 의 「카드 상태」 가 갖는다.
 * 저장하지 않으므로 값을 바꿔도 마이그레이션이 없지만, 계약의 {@code FollowUpConfirmState} 와 값이 같아야 한다.
 */
public enum ConfirmCardState {
    /** 할 일이 챙기는 중이고 그대로 둠을 누르지 않았다. 「다 했어요」 와 「아직이에요」 단추를 그린다. */
    ASK,
    /** 할 일이 챙기는 중이고 그대로 둠을 눌렀다. */
    KEPT,
    /** 할 일이 끝났다. */
    DONE,
    /** 할 일을 그만뒀다. */
    DROPPED,
    /** 할 일이 제안으로 되돌아갔다. 되돌린 뒤 거절한 제안도 같다. */
    UNDONE,
    /** 할 일 줄이 없다. */
    MISSING
}
