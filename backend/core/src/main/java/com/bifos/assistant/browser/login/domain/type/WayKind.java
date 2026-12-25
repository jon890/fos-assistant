package com.bifos.assistant.browser.login.domain.type;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** 로그인 방법의 종류다. 화면을 읽은 모델이 고른다(docs/features/browser/in-chat-login/flow.md 의 「로그인 방법 고르기」). */
public enum WayKind {
    /** 사이트 자체 아이디와 비밀번호다. */
    ID,
    /** 화면의 코드를 휴대폰 앱에 넣는다. */
    CODE,
    /** 화면의 QR 을 휴대폰 앱으로 찍는다. */
    QR,
    /** 다른 서비스 계정으로 들어가는 간편 로그인이다. */
    PROVIDER;


    /** 계약과 판단 답에 쓰는 이름이다. */
    @JsonValue
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }


    /** 화면에 보인 것을 휴대폰 앱으로 옮겨 승인하는 방법인가. */
    public boolean onPhone() {
        return this == CODE || this == QR;
    }
}
