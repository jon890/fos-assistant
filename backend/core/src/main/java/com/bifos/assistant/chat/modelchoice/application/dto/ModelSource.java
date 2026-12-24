package com.bifos.assistant.chat.modelchoice.application.dto;

/** 개인 구독 범주의 모델 후보가 어디서 왔는가다. */
public enum ModelSource {
    /** provider 선언의 목록에서 읽었다. */
    LISTED,
    /** 관리자가 이름으로 추가했고 목록에는 없다. */
    ADDED
}
