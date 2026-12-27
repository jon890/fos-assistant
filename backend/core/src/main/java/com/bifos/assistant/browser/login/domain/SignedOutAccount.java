package com.bifos.assistant.browser.login.domain;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 비밀번호만 묻는 로그인 화면이 보인 계정과 저장한 아이디를 비교한다(docs/features/browser/in-chat-login/design.md 의 설계 DECISION4).
 *
 * <p>어느 글이 계정인지는 판단이 고르고, 같은지는 여기서 글자로만 정한다. 앞뒤 공백과 이어진 공백만 맞춘 뒤 글 덩어리 전체가 같아야 한다. 일부만 같거나 가려진
 * 아이디({@code ab***@example.com})는 다른 계정으로 본다. 아이디와 화면 글을 로그에 내지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SignedOutAccount {

    /** 판단이 고른 계정 글이 그 아이디와 글자까지 같은가. 고른 글이 없거나 아이디가 비었으면 거짓이다. */
    public static boolean matches(JudgeSlot.Result shown, byte[] username) {
        return shown != null && matches(shown, shown.digest(), username);
    }


    /**
     * 판단이 고른 그 글 번호의 글이 {@code now} 에서 그 아이디와 글자까지 같은가. 판단한 뒤 계정이 바뀐 화면에 넣지 않게 넣기 직전에 다시 읽은 화면으로 본다. 같은
     * 아이디가 화면의 다른 자리에 남아 있는 것은 보지 않는다.
     */
    public static boolean matches(JudgeSlot.Result shown, LoginScreenDigest now, byte[] username) {
        if (shown == null || shown.judgment() == null || shown.judgment().flow() == null) {
            return false;
        }
        Integer picked = shown.judgment().flow().signedOutAccount();
        return picked != null && same(now.text(picked), username);
    }


    private static boolean same(Optional<LoginScreenDigest.Text> text, byte[] username) {
        String wanted = AccountItems.normalize(new String(username, StandardCharsets.UTF_8));
        return !wanted.isEmpty() && text.map(found -> AccountItems.normalize(found.text())).filter(wanted::equals).isPresent();
    }
}
