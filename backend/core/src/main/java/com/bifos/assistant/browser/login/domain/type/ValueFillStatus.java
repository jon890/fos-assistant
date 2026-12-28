package com.bifos.assistant.browser.login.domain.type;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** 비서가 고른 칸에 저장한 값을 넣은 결과다(docs/features/browser/assistant-login/design.md 의 "값 넣기 도구"). */
public enum ValueFillStatus {
    /** 넣고 고른 단추를 눌렀다. */
    SUBMITTED,
    /** 넣기만 했다. */
    FILLED,
    /** 넣었지만 냈는지 확인하지 못했다. */
    SUBMITTED_UNKNOWN,
    /** 화면을 새로 열었고, 고른 칸이 그대로 있지 않아 넣지 않았다. */
    REOPENED,
    NO_SAVED_VALUE,
    NOT_ALLOWED_PAGE,
    NEW_PASSWORD_PAGE,
    /** 비밀번호만 묻는 화면이 저장한 계정의 것인지 확인하지 못했다. */
    OTHER_ACCOUNT,
    PAGE_CHANGED,
    COVERED,
    HUMAN_HELD,
    ATTEMPTS_USED,
    /** 사람이 할 단계가 나왔거나 앞서 낸 값으로 로그인을 마쳤는지 모르는 사이트다. 사용자가 없는 실행이 받을 사람 없는 인증 요청을 보내지 않게 한다. */
    NEEDS_PERSON,
    ALREADY_REJECTED;


    /** 값이 화면의 칸에 들어갔거나 들어갔을 수 있는가. */
    public boolean entered() {
        return this == SUBMITTED || this == FILLED || this == SUBMITTED_UNKNOWN;
    }


    /** 한 일의 시도로 세는가. 넣지 않았어도 비서가 로그인을 처음부터 되풀이하게 하는 거절은 센다. 세지 않으면 같은 로그인을 끝없이 다시 한다. */
    public boolean counted() {
        return entered() || this == OTHER_ACCOUNT || this == PAGE_CHANGED;
    }


    /** 도구의 결과에 쓰는 글이다. */
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }


    /** 브라우저 서비스가 답한 글이다. 모르는 글이면 비어 있다. */
    public static Optional<ValueFillStatus> of(String code) {
        return Arrays.stream(values()).filter(status -> status.code().equals(code)).findFirst();
    }
}
