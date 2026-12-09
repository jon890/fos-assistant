package com.bifos.assistant.followup.application.dto;

/** 확인 카드를 만들려 한 결과다. 끝내기 도구가 이 값으로 모델에게 줄 결과를 고른다. */
public enum ConfirmCardOutcome {
    /** 카드를 새로 만들었다. */
    SHOWN,
    /** 이 대화에 그 할 일의 누르지 않은 카드가 있거나, 같은 답의 같은 할 일 카드가 이미 있다. 새로 만들지 않았다. */
    EXISTS,
    /** 이 답의 카드가 상한에 닿았다. 만들지 않았다. */
    TOO_MANY,
    /** 할 일이 그 사이 챙기는 상태가 아니게 됐거나 없어졌다. 만들지 않았다. */
    NOT_OPEN
}
