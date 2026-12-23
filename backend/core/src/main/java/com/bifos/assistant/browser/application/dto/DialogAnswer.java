package com.bifos.assistant.browser.application.dto;

/** 사이트의 확인 창에 답한 결과다. */
public enum DialogAnswer {
    ANSWERED,
    /** 그 글의 창이 지금 없거나 이 이미지가 답하기를 모른다. 답하지 않았다. */
    NOT_ANSWERED,
    /** 답이 갔는지 모른다. 다시 보내지 않는다. */
    UNSURE
}
