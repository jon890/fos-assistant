package com.bifos.assistant.browser.lock.application.dto;

/** 앞서 띄운 로그인 카드가 새 글의 turn 을 막았을 때 비서가 그 카드에 바라는 것이다. 새 글의 뜻은 비서가 읽고, 서버는 글을 가려내지 않는다. */
public enum LoginCardWish {
    /** 무엇이 막았는지만 읽는다. */
    ASK,
    /** 새 글이 같은 로그인을 다시 부탁했다. 새 카드로 바꾼다. */
    REPLACE,
    /** 새 글이 그 로그인을 마쳤다거나 기다려 달라는 말이다. 카드를 그대로 두고, 로그인이 끝나면 하던 일을 이어 간다. */
    KEEP
}
