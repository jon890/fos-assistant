package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.WayKind;
import java.time.Instant;

/**
 * 한 로그인에서 방법을 고른 진행이다(docs/features/browser/in-chat-login/flow.md 의 「로그인 방법 고르기」). 진행 기록의 잠금을 쥔 쪽만 읽고 바꾼다. 코드 글은
 * 바뀐 코드를 한 번만 다시 판단하려고 {@link #rotated} 에만 잠깐 두고, 카드가 닫히면 {@link #forget} 이 지운다.
 */
final class LoginWayStage {

    /** 사람이 고른 방법이다. 고르지 않았으면 null 이다. */
    WayKind chosen;
    /** 사람이 "다른 방법" 을 눌렀다. 이 흐름에서는 기억한 방법으로 바로 가지 않는다. */
    boolean asked;
    /** 이 흐름에서 방법이 둘 이상인 화면을 보았다. 그 뒤의 카드는 "다른 방법" 을 보인다. */
    boolean seen;
    /** 방금 카드에서 아이디와 비밀번호를 고른 화면인가. 간편 로그인 단추를 함께 보이지 않는다. */
    boolean fields;
    /** 카드에 보인 앱 방법이다. 이 방법으로 끝나면 기억한다. 보이지 않았으면 null 이다. */
    WayKind onPhone;
    /** 앱 방법을 보인 화면의 호스트다. 로그인 탭 없이 끝날 때 방법을 기억하는 데 쓴다. */
    String host;
    /** 고른 방법이 화면에 나오지 않아 한 번 더 판단하게 했는가. */
    boolean retried;
    /** 판단한 뒤 화면에서 바뀐 것을 보고 다시 판단하게 한 코드와 그 횟수다. */
    String rotated;
    int rotations;
    /** 새 코드를 마지막으로 받은 때다. 두 번 누른 것으로 코드를 두 번 바꾸지 않는다. */
    Instant refreshedAt;
    /** 카드를 만드는 동안만 두는 지금 화면의 요약이다. 코드 글을 판단 때가 아니라 지금 화면에서 꺼낸다. */
    LoginScreenDigest live;


    void choose(WayKind kind) {
        chosen = kind;
        asked = false;
        onPhone = null;
        renew();
    }


    /** 고른 것을 버리고 목록으로 돌아간다. */
    void back() {
        choose(null);
        asked = true;
    }


    /** 새 화면을 보므로 다시 판단한 횟수를 처음부터 센다. */
    void renew() {
        retried = false;
        rotated = null;
        rotations = 0;
    }


    /** 방법을 고르는 화면을 다룬 적이 있는가. 그 화면의 요약에는 코드가 있을 수 있다. */
    boolean touched() {
        return seen || onPhone != null || host != null;
    }


    /** 코드 글과 화면 요약을 지운다. */
    void forget() {
        rotated = null;
        live = null;
    }
}
