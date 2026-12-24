package com.bifos.assistant.browser.login.application.dto;

/** 승인한 구매가 연 결제 창에 본인 정보를 넣고 결제 앱으로 요청한 결과다. */
public enum PaymentIdentityOutcome {
    /** 칸을 채우고 요청 단추를 눌렀다. */
    REQUESTED,
    /** 브라우저에 보냈지만 요청이 됐는지 모른다. 다시 보내지 않는다. */
    UNSURE,
    /** 적지 않은 칸이나 비밀번호 칸이 있어 사람이 해야 하는 화면이다. 아무 값도 넣지 않았다. */
    UNFIT,
    /** 적은 요소가 그 화면에 없거나 종류가 맞지 않는다. 아무 값도 넣지 않았다. */
    INVALID,
    /** 화면을 읽지 못했다. 아무 값도 넣지 않았다. */
    UNREADABLE,
    /** 보내기 전에 사람이 브라우저를 가져갔다. 아무 값도 넣지 않았다. */
    TAKEN,
    /** 넣을 값이 저장돼 있지 않거나 한 시간 동안 쓸 수 있는 횟수를 다 썼다. 아무 값도 넣지 않았다. */
    NO_IDENTITY
}
