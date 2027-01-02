package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.OfferedProvider;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginProviderPressFailure;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 로그인 카드에서 고른 간편 로그인이다(docs/features/browser/in-chat-login/design.md 의 「PR7 고른 단추와 새 탭, 팝업」, 스펙 REQ20, DECISION55).
 *
 * <p>사람이 카드에서 고른 글의 단추만, Control Plane 이 연 로그인 탭에서 누른다. 멈춘 탭의 단추는 누르지 않는다. 이미 단추를 누른 진행 기록이면 다시
 * 누르지 않아, 카드를 다시 펼치거나 다른 기기에서 불러도 승인 요청이 다시 가지 않는다. 같은 단추를 다시 누르는 길은 「다시 요청」 뿐이다. 부르는 쪽이
 * 주인과 넘기기를 확인한 뒤 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProviderLogins {

    private final BrowserLogins logins;
    private final BrowserLoginDriver driver;
    private final LoginJudging judging;
    private final ProviderSteps steps;
    private final LoginCards cards;
    private final SavedLogins savedLogins;
    private final Clock clock;


    /**
     * 고른 번호({@code choiceId})의 간편 로그인 단추를 누르고 계정 로그인 탭을 따라간 단계를 돌려준다. 카드에 보인 판단이 고른 제공자 단추나 기억한 방식의
     * 번호일 때만 그 글의 단추를 누른다. 로그인 탭이 없으면 로그인 잠금을 잡고 새로 연다. 탭을 열지 못하면 사람이 고른 단추일 때만 누르지 못했다는 안내를
     * 단다. 사람이 고른 단추를 그 탭에서 찾지 못하거나 누르지 못하면 그 안내를 달고 그 탭을 다시 판단한다. 칸과 선택지는 그 판단이 끝난 뒤에만 다시 보인다.
     * 지금 판단에 없는 번호면 누르지 않고 안내 없이 카드를 돌려준다.
     *
     * @throws ApiException 같은 넘기기에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}, 카드가 닫혔으면 {@code CONVERSATION_NOT_FOUND}, 사람이 쥐고
     * 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public LoginCardState method(BrowserKey browserKey, UUID key, String stuckTab, String choiceId) {
        LoginEntry entry = logins.lockedLoginEntry(browserKey, key);
        try {
            Instant now = clock.instant();
            entry.retainedAt = now;
            if (entry.finished) {
                return LoginCards.state(entry, null);
            }
            if (entry.reenter) {
                // 저장할 값을 다시 받는 동안은 화면을 다시 판단하지 않는다. 판단이 끝을 보면 값을 받기 전에 로그인을 마쳐 저장하지 못한다
                entry.refusedReason = null;
                return LoginCards.reenter(entry);
            }
            if (entry.provider != null) {
                // 이미 간편 로그인을 따라가는 중이다. 다시 누르지 않고 지금 카드를 읽은 것과 같은 카드를 돌려준다
                return BrowserLogins.refusal(entry, shown(entry, browserKey));
            }
            entry.unfilled = false;
            entry.unpressed = null;
            entry.unpressedReason = null;
            entry.refusedReason = null;
            List<OfferedProvider> shown = LoginJudging.offered(entry, entry.shown);
            List<LoginMethod.Option> options = shown.stream().map(OfferedProvider::option).toList();
            Optional<OfferedProvider> picked = shown.stream().filter(each -> each.choice().id().equals(choiceId)).findFirst();
            if (entry.tab == null && !cards.openTab(entry, browserKey, stuckTab)) {
                entry.step = LoginStep.UNKNOWN;
                LoginCardState unopened = new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab);
                if (picked.isEmpty()) {
                    return unopened;
                }
                // 사람이 고른 단추를 누를 탭이 없다. 카드를 다시 읽어도 같은 선택지로 조용히 돌아가지 않게 안내를 남긴다
                entry.unpressed = picked.get().choice().name();
                entry.unpressedReason = LoginProviderPressFailure.TAB_UNAVAILABLE;
                entry.viewed = unopened.withUnpressed(entry.unpressed, entry.unpressedReason);
                return entry.viewed;
            }
            Optional<LoginMethod.Option> chosen = picked.map(OfferedProvider::option);
            int before = entry.presses;
            Optional<Judged> pressed = chosen.or(() -> remembered(browserKey, entry, shown, choiceId))
                .flatMap(option -> steps.press(entry, option, options, true, chosen.isPresent()));
            if (pressed.isPresent()) {
                entry.recordHumanActivity(now);
                log.info("card provider login step site={} step={}", entry.site, pressed.get().step());
                return logins.collapse(entry, before, LoginCardMarks.PROVIDER, logins.appliedProvider(entry, pressed.get()));
            }
            // 같은 글의 단추가 없거나 누르지 못했다. 기억한 방식으로 왔어도 이 흐름에서는 선택지를 다시 보인다(스펙 REQ21)
            entry.methodMissing = true;
            if (picked.isPresent()) {
                return refused(entry, browserKey, picked.get().choice().name());
            }
            entry.unpressedReason = null;
            Judged judged = driver.judge(browserKey, entry.tab, entry.progress);
            entry.step = judged.step();
            LoginCardState state = LoginCards.state(entry, judged.form());
            // 선택지를 바로 다시 보이려고 새 판단을 기다리지 않는다
            return judged.form() == null ? state : judging.formCard(entry, judged.form(),
                cards.offer(browserKey, entry.site, state, judged.form(), entry.progress.submitted().isPresent(), LoginJudging.providers(entry, entry.shown), true));
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 사람이 고른 단추를 누르지 못한 카드다. 앞 판단은 멈춘 탭이나 누르기 전 화면의 것이라 잊고 지금 로그인 탭을 다시 판단한다. 그 판단이 끝날 때까지 카드는 안내와 큰
     * "화면 열기", 읽는 중 표시만 보인다.
     */
    private LoginCardState refused(LoginEntry entry, BrowserKey browserKey, String name) {
        entry.shown = null;
        entry.unpressed = name;
        entry.viewed = new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.JUDGING, List.of(), null, null).withUnpressed(name, entry.unpressedReason);
        return shown(entry, browserKey);
    }


    /**
     * 누르지 않고 돌려줄 지금 탭의 카드다. 카드 읽기와 같은 길로 만들어, 탭이 다른 사이트로 옮겨 갔으면 그 사이트의 칸을 원래 사이트 이름으로 보이지 않는다. 다른 요청이 잠금을 쥔 동안의
     * 읽기도 이 카드를 받는다.
     */
    private LoginCardState shown(LoginEntry entry, BrowserKey browserKey) {
        entry.viewed = logins.viewTab(entry, browserKey);
        return entry.viewed;
    }


    /**
     * 기억한 방식의 번호면 지금 판단의 선택지 가운데 같은 제공자 단추다. 둘 다 제공자 등록 도메인이 있으면 그것으로, 옛 기록이면 글로 찾는다. 단추 글이
     * 바뀌어도 같은 제공자면 지금 화면의 글로 누른다(설계 DECISION41). 판단에 그 단추가 없으면 기억한 글 그대로 누르기를 해 본다.
     */
    private Optional<LoginMethod.Option> remembered(BrowserKey browserKey, LoginEntry entry, List<OfferedProvider> shown, String choiceId) {
        return savedLogins.method(browserKey.userId(), entry.site).filter(known -> LoginCards.method(known.name(), known.label()).id().equals(choiceId))
            .map(known -> shown.stream().filter(each -> known.sameProvider(each.site(), each.choice().label())).findFirst()
                .map(OfferedProvider::option).orElseGet(() -> new LoginMethod.Option(known.name(), known.label(), known.providerSite())));
    }
}
