package com.bifos.assistant.finishedwork.domain.type;

/** 완료한 일 줄의 상태 표시다. 원본 상태와의 대응은 docs/features/chat/todo-screen/design.md 의 「상태 대응」 표가 갖는다. */
public enum FinishedState {
    DONE,
    FAILED,
    DROPPED,
    UNKNOWN
}
