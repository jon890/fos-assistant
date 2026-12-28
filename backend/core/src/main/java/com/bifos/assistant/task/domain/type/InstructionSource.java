package com.bifos.assistant.task.domain.type;

/** 예약 작업의 지시를 저장한 쪽이다. 저장하지 않는다. */
public enum InstructionSource {
    /** 사용자가 작업 화면에서 저장했다. 보이는 지시를 그대로 저장한 것도 사용자가 정한 것이다. */
    SCREEN,
    /** 사용자가 직접 쓴 글로만 시작한 루트 실행이 대화 도구로 저장했다. 지시 글은 비서가 옮겨 적었으므로 사용자의 글과 대조한다. */
    MESSAGE,
    /** 그 밖의 실행이나 서버가 저장했다. 사용자가 정한 지시로 보지 않는다. */
    ASSISTANT
}
