package com.bifos.assistant.browser.simpleauth.application.dto;

/** 저장한 본인 정보만으로 간편인증을 요청한 결과다. */
public enum SimpleAuthAuto {
    /** 요청하지 않았다. 카드에서 사람이 넣는다. */
    NOT_SENT,
    /** 요청했고 휴대폰 승인을 기다린다. */
    REQUESTED,
    /** 응답을 잃어 요청이 갔는지 모른다. 화면을 다시 읽으며 기다린다. */
    UNSURE,
    /** 사이트가 까닭을 알리며 요청을 받지 않았다. 비서가 고쳐 다시 청한다. */
    REFUSED,
    /** 비서가 고르지 않은 동의가 켜져 본인 정보를 넣지 않고 멈췄다. 비서가 동의를 다시 고른다. */
    AGREE_CHANGED,
    /** 화면이 그사이 바뀌어 본인 정보를 넣지 못했다. 비서가 화면을 다시 읽는다. */
    NOT_FILLED
}
