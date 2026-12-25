package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.AccountItems;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.shared.error.FailureCause;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 제공자의 계정 고르기 화면에서 전에 고른 계정이 어느 요소인지 알아내고, 고른 계정을 기억하는 값을 만든다(docs/features/browser/in-chat-login/flow.md 의
 * 「로그인 고리」, 스펙 DECISION80, DECISION81). 어느 계정을 고를지는 정하지 않는다. 맞는 요소 번호를 판단의 맥락에 넣고, 누를지는 판단의 {@code auto} 가
 * 정한다.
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
    private final SavedLogins savedLogins;
    private final LoginScreens elements;


    /**
     * 그 화면에서 이 흐름에 고른 계정이나, 이 사이트에 같은 제공자로 로그인하며 기억한 계정과 맞는 요소 번호다. 지금 보는 화면이 그 제공자의 {@code https}
     * 화면이고 맞는 요소가 하나뿐일 때만이다. 판단의 맥락이 되고 계정 글은 내지 않는다. 던지지 않는다.
     */
    Optional<Integer> remembered(LoginEntry entry, LoginScreenDigest digest) {
        ProviderStage stage = entry.provider;
        if (stage == null || stage.sameSite || stage.account == null || !digest.https()
            || LoginSites.site(digest.host()).filter(site -> site.equals(stage.accountSite)).isEmpty()) {
            return Optional.empty();
        }
        try {
            List<String> known = !stage.chosenAccount.isEmpty() ? stage.chosenAccount
                : savedLogins.method(entry.userId, entry.site).filter(method -> method.kind() == LoginMethod.Kind.PROVIDER
                    && method.sameProvider(stage.site, stage.label) && (method.providerSite() == null || method.providerSite().equals(stage.accountSite)))
                    .map(LoginMethod::account).orElse(List.of());
            if (known.isEmpty()) {
                return Optional.empty();
            }
            List<Integer> pressable = digest.elements().stream().filter(element -> LoginEntry.pressable(element, digest)).map(LoginScreenDigest.Element::n)
                .toList();
            return AccountItems.of(digest, pressable, null).byRemembered(known, chunk -> mac(entry.userId, chunk)).map(LoginScreenDigest.Element::n);
        } catch (RuntimeException ex) {
            log.warn("login remembered account lookup failed site={} cause={}", entry.site, FailureCause.trace(ex));
            return Optional.empty();
        }
    }


    /**
     * 누르기 직전에 그 탭을 다시 읽어, 같은 문서의 그 항목 글이 판단 때와 글자 그대로(숫자 포함) 같은가. 화면 지문과 누르기 확인은 숫자를 빼고 보므로, 판단이
     * 도는 사이 숫자만 다른 계정으로 바뀐 항목을 누르지 않게 하려는 것이다.
     */
    boolean unchanged(LoginEntry entry, String tab, LoginScreenDigest judged, int n) {
        List<String> chunks = AccountItems.of(judged, List.of(n), null).chunks(n);
        return elements.digest(entry.browserKey, tab).filter(now -> now.timeOrigin() == judged.timeOrigin())
            .map(now -> AccountItems.of(now, List.of(n), null).chunks(n)).filter(chunks::equals).isPresent();
    }


    /** 고른 계정 항목을 이 흐름의 계정으로 둔다. 로그인이 끝나면 방식과 함께 기억한다. HMAC 을 내지 못하면 두지 않는다. */
    void chosen(LoginEntry entry, List<String> chunks) {
        if (entry.provider != null && !chunks.isEmpty()) {
            macs(entry.userId, chunks).ifPresent(macs -> entry.provider.chosenAccount = macs);
        }
    }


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
            log.warn("login account mac failed cause={}", FailureCause.trace(ex));
            return Optional.empty();
        }
    }
}
