package com.bifos.assistant.browser.login.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 판단 자리({@link JudgeSlot})와 끝 확인의 키다(docs/features/browser/in-chat-login/design.md 의 「오류 창의 글을 모은다」 4). 화면 요약의 지문에 그
 * 진행 기록의 누르기 차례를 더한다. 누른 뒤의 화면은 지문이 누르기 전과 같아도 앞 판단을 다시 쓰지 않고 새로 판단한다. 누르기 차례가 0 이면 지문
 * 그대로라 누르기 전의 판단은 지금과 같은 키다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class JudgeKeys {

    /** 그 요약을 그 누르기 차례에서 판단한 결과의 키다. */
    public static String of(LoginScreenDigest digest, int presses) {
        return of(digest.fingerprint(), presses);
    }


    /** 지문과 누르기 차례의 키다. */
    public static String of(String fingerprint, int presses) {
        return presses == 0 ? fingerprint : fingerprint + "#" + presses;
    }
}
