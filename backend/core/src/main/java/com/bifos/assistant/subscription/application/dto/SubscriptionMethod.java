package com.bifos.assistant.subscription.application.dto;

/** 개인 구독을 연결하는 방법이다. provider 선언이 정한다. */
public enum SubscriptionMethod {
    /** 사용자가 토큰을 붙여 넣는다. */
    TOKEN,
    /** 버튼을 누르고 회사 화면에서 승인한다. */
    LOGIN
}
