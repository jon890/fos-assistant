package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.OfferedProvider;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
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

    /** 고른 방식의 이름을 모를 때 안내에 쓰는 이름이다. */
    static final String ANY = "간편 로그인";

    private final BrowserLogins logins;
    private final BrowserLoginDriver driver;
    private final ProviderSteps steps;
    private final LoginCards cards;
    private final SavedLogins savedLogins;
    private final Clock clock;


    /**
     * 고른 번호({@code choiceId})의 간편 로그인 단추를 누르고 계정 로그인 탭을 따라간 단계를 돌려준다. 카드에 보인 판단이 고른 제공자 단추나 기억한 방식의
     * 번호일 때만 그 글의 단추를 누른다. 로그인 탭이 없으면 로그인 잠금을 잡고 새로 연다. 같은 글의 단추가 없거나 누르지 못하면 선택지를 다시 돌려주고, 사람이
     * 고른 단추면 누르지 못했다는 안내를 단다.
     *
     * @throws ApiException 같은 넘기기에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}, 카드가 닫혔으면 {@code CONVERSATION_NOT_FOUND}, 사람이 쥐고
     * 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public LoginCardState method(Long userId, UUID key, String stuckTab, String choiceId) {
        LoginEntry entry = logins.lockedLoginEntry(userId, key);
        try {
            Instant now = clock.instant();
            entry.retainedAt = now;
            if (entry.finished) {
                return LoginCards.state(entry, null);
            }
            if (entry.provider != null) {
                return LoginCards.state(entry, driver.judge(userId, entry.working(), entry.progress).form());
            }
            JudgeSlot.Result seen = entry.shown;
            List<OfferedProvider> shown = LoginJudging.offered(entry, seen);
            Optional<String> name = nameOf(entry, shown, choiceId);
            entry.unfilled = false;
            if (entry.tab == null && !cards.openTab(entry, userId, stuckTab)) {
                entry.step = LoginStep.UNKNOWN;
                entry.unpressed = name.orElse(null);
                return BrowserLogins.unpressed(entry,
                    new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab));
            }
            List<LoginMethod.Option> options = shown.stream().map(OfferedProvider::option).toList();
            Optional<LoginMethod.Option> chosen = shown.stream().filter(each -> each.choice().id().equals(choiceId)).findFirst()
                .map(OfferedProvider::option);
            int before = entry.presses;
            Optional<Judged> pressed = chosen.or(() -> remembered(userId, entry, shown, choiceId))
                .flatMap(option -> steps.press(entry, option, options, true, chosen.isPresent()));
            if (pressed.isPresent()) {
                entry.recordHumanActivity(now);
                log.info("card provider login step site={} step={}", entry.site, pressed.get().step());
                return logins.collapse(entry, before, LoginCardMarks.PROVIDER, logins.applied(entry, pressed.get()));
            }
            // 누르지 못했으므로 카드가 보이던 판단은 아직 맞다. 다시 판단하는 동안에도 선택지를 그대로 보인다
            entry.shown = entry.shown == null ? seen : entry.shown;
            // 기억한 방식의 번호는 사람이 누르지 않고 웹이 저절로 고른 것이라 안내하지 않는다
            entry.unpressed = name.orElseGet(() -> rememberedId(userId, entry, choiceId) ? null : ANY);
            // 같은 글의 단추가 없거나 누르지 못했다. 기억한 방식으로 왔어도 이 흐름에서는 선택지를 다시 보인다(스펙 REQ21)
            entry.methodMissing = true;
            Judged judged = driver.judge(userId, entry.tab, entry.progress);
            entry.step = judged.step();
            LoginCardState state = LoginCards.state(entry, judged.form());
            entry.viewed = BrowserLogins.unpressed(entry, judged.form() == null ? state
                : cards.offer(userId, entry.site, state, judged.form(), entry.progress.submitted().isPresent(), LoginJudging.providers(entry, entry.shown), true));
            return entry.viewed;
        } finally {
            entry.lock.unlock();
        }
    }


    /** 고른 번호의 방식 이름이다. 화면이 다시 판단돼 지금 판단에 그 번호가 없으면 마지막으로 보인 카드의 선택지에서 찾는다. 기억한 방식의 번호면 빈 값이다. */
    private static Optional<String> nameOf(LoginEntry entry, List<OfferedProvider> shown, String choiceId) {
        Stream<LoginCardState.Choice> viewed = entry.viewed == null ? Stream.empty() : entry.viewed.providers().stream();
        return Stream.concat(shown.stream().map(OfferedProvider::choice), viewed).filter(choice -> choice.id().equals(choiceId))
            .map(LoginCardState.Choice::name).findFirst();
    }


    private boolean rememberedId(Long userId, LoginEntry entry, String choiceId) {
        return savedLogins.method(userId, entry.site).filter(known -> LoginCards.method(known.name(), known.label()).id().equals(choiceId)).isPresent();
    }


    /**
     * 기억한 방식의 번호면 지금 판단의 선택지 가운데 같은 제공자 단추다. 둘 다 제공자 등록 도메인이 있으면 그것으로, 옛 기록이면 글로 찾는다. 단추 글이
     * 바뀌어도 같은 제공자면 지금 화면의 글로 누른다(설계 DECISION41). 판단에 그 단추가 없으면 기억한 글 그대로 누르기를 해 본다.
     */
    private Optional<LoginMethod.Option> remembered(Long userId, LoginEntry entry, List<OfferedProvider> shown, String choiceId) {
        return savedLogins.method(userId, entry.site).filter(known -> LoginCards.method(known.name(), known.label()).id().equals(choiceId))
            .map(known -> shown.stream().filter(each -> known.sameProvider(each.site(), each.choice().label())).findFirst()
                .map(OfferedProvider::option).orElseGet(() -> new LoginMethod.Option(known.name(), known.label(), known.providerSite())));
    }
}
