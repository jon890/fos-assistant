package com.bifos.assistant.browser.login.domain.type;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** 사용 기록의 고정 까닭 코드다. JSON 에는 {@link #code()} 로 남는다. 값과 화면 글은 담지 않는다. */
public enum SavedLoginReason {
    WRONG_PASSWORD,
    WRONG_UNSURE,
    NEEDS_HUMAN,
    TIMEOUT,
    RATE_LIMITED,
    NOT_LOGIN_PAGE,
    UNRELATED_RUN,
    /** 이미 저장된 사이트 차단 기록을 읽을 때만 쓰는 옛 사유다. */
    SITE_BLOCKED,
    /** 로그인 방식을 기록하거나 바꾸거나 지웠다. */
    METHOD,
    /** 기억한 간편 로그인과 같은 글의 단추를 화면에서 찾지 못했다. */
    METHOD_MISSING,
    /** 경계는 맞는데 판단이 로그인 화면이 아니라고 봐 값을 풀지 않았다. 막음 알림을 내지 않는다. */
    JUDGED_NOT_LOGIN,
    /** 저장값을 넣고 제출하자 사이트가 오류 창이나 오류 글로 로그인을 받지 않았다. 줄 상태는 바꾸지 않는다(in-chat-login 설계 「PR11 자동 로그인의 거부」). */
    SITE_REJECTED,
    /** 저장값을 넣고 제출한 칸이 글 없이 다시 보였다. 확인 안 됨인 줄만 다시 확인으로 바꾼다(in-chat-login 설계 「PR11 자동 로그인의 거부」). */
    SILENT_RETURN;


    /** 기록과 응답에 쓰는 소문자 코드다. */
    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }


    /** 코드를 읽는다. 모르는 코드면 빈 값이다. */
    public static Optional<SavedLoginReason> fromCode(String code) {
        return Arrays.stream(values()).filter(reason -> reason.code().equals(code)).findFirst();
    }
}
