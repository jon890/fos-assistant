package com.bifos.assistant.connector.action.domain.type;

/** 예약 작업이 한 쓰기를 되돌리는 길이다. */
public enum RunWriteUndo {
    /** 플러그인이 되돌리는 도구를 선언했다. 대화에서 부탁하면 되돌린다. */
    TOOL,
    /** 되돌릴 수 있는 쓰기지만 되돌리는 도구를 따로 선언하지 않았다. 같은 도구로 반대로 바꾸거나 그 서비스의 화면에서 되돌린다. */
    MANUAL,
    /** 쓰지 못한 것이 분명해 되돌릴 것이 없거나, 지금 선언으로는 되돌릴 수 있는지 알 수 없다. */
    NONE
}
