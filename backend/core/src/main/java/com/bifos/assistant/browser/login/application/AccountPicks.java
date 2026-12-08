package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 제공자의 계정 고르기 화면에서 고른 계정을 기억하는 값이다(docs/features/browser/in-chat-login/design.md 의 「PR9 동의와 계정 고르기」, 설계 DECISION47).
 *
 * <p>고른 계정 항목 안의 글 덩어리마다 주인의 데이터 key 에서 이 쓰임({@value #PURPOSE})만의 key 를 뽑아 HMAC-SHA256 을 내고, 앞 16바이트를 base64url 로
 * 둔다. 원문은 두지 않는다. key 가 사용자마다 달라 다른 사용자의 기억은 맞지 않는다. 덩어리 글은 로그에 넣지 않는다.
 *
 * <p>login 의 흐름 빈(LoginJudging, SavedLoginFill, ProviderSteps, LoginApprovals, BrowserLogins)을 주입하지 않는다. 그 빈들이 이 빈을 쓴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountPicks {

    /** HMAC key 를 뽑는 쓰임 이름이다. 바꾸면 기억한 계정이 모두 맞지 않게 된다. */
    static final String PURPOSE = "login_account";
    /** 기억하는 HMAC 의 바이트 수다. 칸 상한 안에 들게 자른다. 한 화면의 계정 항목 사이에서 겹칠 일은 없다. */
    private static final int MAC_BYTES = 16;

    private final OwnedTextCipher cipher;


    /**
     * 덩어리마다의 HMAC 이다. 하나라도 내지 못하면(암호화가 꺼졌거나 key 를 풀지 못함) 빈 값이고 계정을 기억하지 않는다.
     *
     * @param chunks 계정 항목 안의 글 덩어리
     */
    Optional<List<String>> macs(Long userId, List<String> chunks) {
        List<String> found = new ArrayList<>();
        for (String chunk : chunks) {
            Optional<String> mac = mac(userId, chunk);
            if (mac.isEmpty()) {
                return Optional.empty();
            }
            found.add(mac.get());
        }
        return found.isEmpty() ? Optional.empty() : Optional.of(List.copyOf(found));
    }


    /** 덩어리 하나의 HMAC 이다. 내지 못하면 빈 값이다. */
    Optional<String> mac(Long userId, String chunk) {
        try {
            return cipher.mac(KeyOwner.user(userId), PURPOSE, chunk)
                .map(bytes -> Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(bytes, MAC_BYTES)));
        } catch (IllegalStateException ex) {
            log.warn("login account mac failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
