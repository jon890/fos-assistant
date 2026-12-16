package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.login.application.dto.AccountTab;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.domain.AccountItems;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 제공자의 계정 고르기 화면에서 서버가 계정 항목을 고르고, 고른 계정을 기억하는 값을 만든다(docs/features/browser/in-chat-login/design.md 의 「PR9 동의와
 * 계정 고르기」, 「PR8 값 넣기와 제출의 경계」 의 서버가 누르는 다섯 행, 설계 DECISION47, 스펙 REQ30, DECISION80, DECISION81).
 *
 * <p>서버가 사람 없이 고르는 것은 그 사이트에 그 제공자로 로그인한 적이 있는 조합(사이트 줄의 방식)이고 동의 안내가 없는 계정 고르기 화면에서, 저장 아이디와
 * 글자가 같은 항목 하나나 기억한 계정을 모두 품은 항목 하나뿐이다. 처음 쓰는 조합의 계정 항목과 동의 허용 단추는 누르지 않는다. 문서마다 한 번만 해 본다.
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
    private final SavedLoginWorkLogs workLogs;
    private final LoginElements elements;


    /**
     * 조건이 맞으면 계정 항목 하나를 누르고 고른 계정의 HMAC 을 간편 로그인 진행에 둔다. 누르기 직전에 그 탭을 다시 읽어 같은 문서의 그 항목 글 덩어리가
     * 판단 때와 글자 그대로(숫자 포함) 같을 때만 누른다. 화면 지문과 누르기 확인은 숫자를 빼고 보므로, 판단이 도는 사이 숫자만 다른 계정으로 바뀐 항목을
     * 고르지 않게 하려는 것이다. 누르지 않았거나 누르지 못하면 거짓이다. 던지지 않는다. 진행 기록의 잠금을 쥔 쪽이 트랜잭션 밖에서 부른다.
     *
     * @param tab 판단한 탭
     */
    boolean press(LoginEntry entry, String tab, JudgeSlot.Result result) {
        try {
            Optional<LoginScreenDigest.Element> chosen = choose(entry, tab, result);
            Optional<LoginScreenDigest.Doc> doc = chosen.flatMap(result.digest()::docOf);
            if (doc.isEmpty()) {
                return false;
            }
            int n = chosen.get().n();
            List<String> chunks = AccountItems.of(result.digest(), result.judgment().accounts(), null).chunks(n);
            boolean unchanged = elements.digest(entry.userId, tab).filter(now -> now.timeOrigin() == result.digest().timeOrigin())
                .map(now -> AccountItems.of(now, List.of(n), null).chunks(n)).filter(chunks::equals).isPresent();
            if (!unchanged) {
                log.info("login account changed before pick site={}", entry.site);
                return false;
            }
            // 비서의 다시 로그인이면 누르기 전에 사람이 가져갔는지 다시 본다
            if (entry.taken.getAsBoolean()) {
                return false;
            }
            entry.pressed();
            if (!elements.press(entry.userId, entry.working(), doc.get(), chosen.get())) {
                return false;
            }
            macs(entry.userId, chunks).ifPresent(macs -> entry.provider.chosenAccount = macs);
            log.info("login account picked site={}", entry.site);
            return true;
        } catch (RuntimeException ex) {
            log.warn("login account pick failed site={} cause={}", entry.site, FailureCause.trace(ex));
            return false;
        }
    }


    /**
     * 바로 로그인과 간편 로그인이 계정 로그인 탭을 판단한 결과로 할 일을 정한다(설계 「PR9 저장한 방식으로 바로 로그인」 의 결과 표). 계정 고르기면
     * {@link #press} 를 해 보고, 동의 화면이면 멈춘다. 다른 방식으로 넘어가지 않는다.
     *
     * @param result 계정 로그인 탭의 판단. 판단할 실행이 없거나 판단이 실패했으면 빈 값이다
     */
    AccountTab afterAccountTab(LoginEntry entry, String tab, Optional<JudgeSlot.Result> result) {
        LoginJudgment judgment = result.map(JudgeSlot.Result::judgment).orElse(null);
        if (judgment == null || !judgment.login()) {
            return AccountTab.OTHER;
        }
        if (judgment.stage() == JudgeStage.CONSENT) {
            return AccountTab.CONSENT;
        }
        if (judgment.stage() != JudgeStage.ACCOUNT) {
            return AccountTab.OTHER;
        }
        return press(entry, tab, result.get()) ? AccountTab.PRESSED : AccountTab.ACCOUNT;
    }


    /**
     * 서버가 고를 계정 항목이다. 아래가 모두 맞을 때만 고르고, 저장 아이디로 맞는 항목이 하나면 그것, 아니면 기억한 계정으로 맞는 항목이 하나면 그것이다.
     *
     * <ul>
     * <li>판단이 계정 고르기이고 동의 안내({@code consent})가 없다. 허용 단추만 있어도 고르지 않는다</li>
     * <li>간편 로그인 진행이 있고 같은 사이트 팝업이 아니며, 판단한 탭이 그 계정 로그인 탭이다</li>
     * <li>그 화면이 {@code https} 이고 등록 도메인이 그 제공자 사이트이며 공개 웹 주소다</li>
     * <li>그 문서에서 아직 해 보지 않았다</li>
     * <li>사이트 줄의 방식이 이 진행의 제공자다(로그인한 적이 있는 조합)</li>
     * </ul>
     */
    Optional<LoginScreenDigest.Element> choose(LoginEntry entry, String tab, JudgeSlot.Result result) {
        LoginJudgment judgment = result.judgment();
        LoginScreenDigest digest = result.digest();
        ProviderStage stage = entry.provider;
        if (judgment == null || !judgment.login() || judgment.stage() != JudgeStage.ACCOUNT || judgment.consent() != null || stage == null
            || stage.sameSite || stage.account == null || !stage.account.tab().equals(tab)) {
            return Optional.empty();
        }
        boolean providerScreen = digest.https() && LoginSites.site(digest.host()).filter(site -> site.equals(stage.accountSite)).isPresent();
        if (!providerScreen || BrowserTabControl.nonPublicAddress(digest.url()) || !stage.accountTried.add(tab + "\n" + digest.timeOrigin())) {
            return Optional.empty();
        }
        Optional<LoginMethod> method = savedLogins.method(entry.userId, entry.site).filter(known -> known.kind() == LoginMethod.Kind.PROVIDER
            && known.sameProvider(stage.site, stage.label) && (known.providerSite() == null || known.providerSite().equals(stage.accountSite)));
        if (method.isEmpty()) {
            return Optional.empty();
        }
        AccountItems items = AccountItems.of(digest, judgment.accounts(), null);
        return byUsername(entry, stage.accountSite, items).or(() -> items.byRemembered(method.get().account(), chunk -> mac(entry.userId, chunk)))
            .filter(element -> LoginEntry.pressable(element, digest));
    }


    /**
     * 제공자 줄의 저장 아이디와 글자가 같은 항목이다. 쓸 수 있는 저장값이 있을 때만 풀고, 풀기 전에 작업 기록을 남기며 남기지 못하면 풀지 않는다. 푼 아이디
     * 바이트는 비교한 뒤 지운다.
     */
    private Optional<LoginScreenDigest.Element> byUsername(LoginEntry entry, String accountSite, AccountItems items) {
        if (!savedLogins.available() || savedLogins.target(entry.userId, accountSite).filter(SavedLoginTarget::hasValues).isEmpty()) {
            return Optional.empty();
        }
        Long workLog;
        try {
            workLog = workLogs.opening(entry.userId, entry.originExecutionId, accountSite);
        } catch (RuntimeException ex) {
            log.warn("login account opening was not logged site={} cause={}", accountSite, FailureCause.trace(ex));
            return Optional.empty();
        }
        Optional<LoginScreenDigest.Element> found = Optional.empty();
        try {
            Optional<LoginCredentials> opened = savedLogins.open(entry.userId, accountSite, Set.of("username"));
            if (opened.isPresent()) {
                try {
                    found = items.byUsername(opened.get().username());
                } finally {
                    opened.get().wipe();
                }
            }
            return found;
        } finally {
            workLogs.finished(workLog, found.isPresent() ? WorkLogResult.DONE : WorkLogResult.FAILED);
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
