package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.ProviderButton;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 진행 기록과 판정으로 로그인 카드의 상태를 만든다(docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」). 로그인 화면에 간편 로그인
 * 단추가 있고 그 사이트의 로그인 방식을 모르면 선택지({@code options})를 더하고, 간편 로그인 방식을 기억했으면 그 방식({@code method})을 더한다
 * (「PR7 간편 로그인 단추 알아보기」, 「PR7 로그인 방식 저장」, 스펙 DECISION55, DECISION60).
 * 단추 글은 카드 응답에만 나가고 로그에는 찾은 개수만 남긴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginCards {

    private final BrowserLoginDriver driver;
    private final BrowserLoginScreen screen;
    private final SavedLogins savedLogins;
    private final BrowserSiteBlocks sites;


    /** 진행 기록 없이 멈춘 탭을 판정한 카드다. 아직 제출하지 않은 로그인 화면이면 간편 로그인 선택지를 더한다. */
    LoginCardState fresh(Long userId, String stuckTab) {
        Optional<LoginForm> form = driver.inspect(userId, stuckTab);
        if (form.isEmpty()) {
            return new LoginCardState("", "", LoginStep.UNKNOWN, List.of(), null, stuckTab);
        }
        String host = form.get().host();
        String site = LoginSites.site(host).orElse(host);
        LoginStep step = form.get().step(LoginForm.Progress.FRESH);
        LoginCardState state = new LoginCardState(site, LoginSites.name(site), step, form.get().cardFields(step), null, stuckTab);
        return offer(userId, site, state, form.get(), false, stuckTab, false);
    }


    /**
     * 로그인을 마친 카드의 멈춘 탭을 새로 고친다. 멈춘 탭에는 로그인 전 화면이 남아 있어, 그대로 두면 이어 가는 실행이 옛 로그인 칸을 읽고 다시 로그인
     * 화면으로 본다. 저장한 로그인으로 다시 로그인한 뒤의 새로 고침과 같다. 멈춘 탭이 로그인 탭을 열 때의 주소({@code startUrl})에 그대로 있을 때만
     * 새로 고친다. 그사이 사람이 그 탭에서 다른 화면(결제 등)으로 갔으면 입력을 지우지 않게 두고, 멈춘 탭을 모르거나 없어졌어도 아무것도 하지 않는다.
     * 던지지 않는다.
     */
    void reloadStuck(Long userId, LoginTab tab) {
        if (tab == null || tab.stuckTab() == null || tab.startUrl() == null) {
            return;
        }
        try {
            if (driver.inspect(userId, tab.stuckTab()).filter(form -> tab.startUrl().equals(form.url())).isEmpty()) {
                return;
            }
            driver.reload(userId, tab.stuckTab());
        } catch (RuntimeException ex) {
            log.warn("card login stuck tab reload failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /**
     * 카드에 간편 로그인 선택지나 기억한 방식을 더한다. 단계가 아이디와 비밀번호나 아이디이거나 아직 제출하지 않은 글자 칸 없는 화면이고, 로그인을 막는
     * 사이트나 그룹이 막은 사이트가 아닐 때만이다. 그 사이트의 방식이 사이트 자체 아이디면 그대로, 간편 로그인이면 단추를 읽지 않고 그 방식을, 모르면 화면에
     * 간편 로그인 단추가 있을 때 선택지를 더한다(스펙 DECISION60).
     *
     * @param submitted 이 로그인 흐름에서 이미 제출했는가
     * @param tab 단추를 읽을 탭
     * @param ignoreMethod 기억한 방식과 같은 글의 단추를 이 흐름에서 찾지 못했다. 방식을 모르는 것처럼 선택지를 다시 보인다(스펙 REQ21)
     */
    LoginCardState offer(Long userId, String site, LoginCardState state, LoginForm form, boolean submitted, String tab, boolean ignoreMethod) {
        boolean screenStep = state.step() == LoginStep.CREDENTIALS || state.step() == LoginStep.USERNAME || (!submitted && form.fields().isEmpty());
        if (!screenStep || sites.loginForUser(userId).test(form.url()) || sites.forUser(userId).test(form.url())) {
            return state;
        }
        Optional<LoginMethod> method = savedLogins.method(userId, site).filter(known -> !ignoreMethod || known.kind() == LoginMethod.Kind.SITE);
        if (method.isPresent()) {
            LoginMethod known = method.get();
            return known.kind() == LoginMethod.Kind.SITE ? state : state.withMethod(new LoginCardState.Option(known.name(), known.label()));
        }
        List<ProviderButton> found = screen.providers(userId, tab).orElse(List.of());
        log.debug("login card providers site={} count={}", site, found.size());
        return found.isEmpty() ? state : state.withOptions(found.stream().map(button -> new LoginCardState.Option(button.name(), button.label())).toList());
    }


    /** 원격 화면을 저장 없이 마친 끝이다. 뒤이은 카드 닫기가 휴대폰 승인 완료로 보고 저장하지 않게 표시한다. */
    static LoginCardState unsaved(LoginEntry entry) {
        entry.unsaved = true;
        return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.DONE, List.of(), null, null);
    }


    /** 원격 화면으로 끝난 로그인의 아이디와 비밀번호를 다시 받는 카드다. */
    static LoginCardState reenter(LoginEntry entry) {
        return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.DONE, List.of("username", "password"), "reenter", null);
    }


    /**
     * 잠금 없이 읽는 마지막 단계다. 칸이 필요 없는 단계(승인 기다림, 끝, 알 수 없음)만 돌려주고, 칸이 필요한 단계이거나 첫 제출이 도는 중이거나
     * 카드가 닫혔으면 null 이다. 칸 없는 응답은 입력칸을 지우기 때문이다.
     */
    static LoginCardState lastKnown(LoginEntry entry) {
        boolean known = entry.finished || entry.step == LoginStep.SETTLED || entry.step == LoginStep.DONE || entry.step == LoginStep.UNKNOWN;
        return entry.ended || !known ? null : state(entry, null);
    }


    static LoginCardState state(LoginEntry entry, LoginForm form) {
        return state(entry, form, entry.expiredBack ? LoginApproval.expiredOnly() : null);
    }


    /**
     * 이번에 읽은 승인 화면({@code approval})을 넣은 카드 상태다. 안내 글은 이 응답에만 나간다. 간편 로그인의 계정 로그인 탭이 있으면 원격 화면으로 열
     * 탭은 그 탭이고, 계정 사이트를 {@code provider} 로 더한다.
     */
    static LoginCardState state(LoginEntry entry, LoginForm form, LoginApproval approval) {
        LoginStep step = entry.finished ? LoginStep.DONE : entry.step;
        List<String> fields = form == null ? List.of() : form.cardFields(step);
        String tab = entry.tab == null || entry.finished ? null : entry.working().tab();
        ProviderStage stage = entry.provider;
        LoginCardState.Provider provider = stage == null || stage.account == null || entry.finished || stage.accountSite.equals(entry.site) ? null
            : new LoginCardState.Provider(stage.accountSite, LoginSites.name(stage.accountSite), stage.name);
        return new LoginCardState(entry.site, LoginSites.name(entry.site), step, fields, entry.notice, tab, entry.finished ? null : approval, List.of(),
            provider, null);
    }
}
