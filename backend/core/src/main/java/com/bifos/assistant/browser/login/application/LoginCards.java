package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.util.Sha256;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 진행 기록과 판정으로 로그인 카드의 상태를 만든다(docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」). 판단이 고른 간편 로그인
 * 단추가 있고 그 사이트의 로그인 방식을 모르면 선택지({@code providers})를 더하고, 간편 로그인 방식을 기억했으면 그 방식({@code method})을 더한다
 * (「PR7 로그인 방식 저장」, 「PR8 단계와 카드」, 스펙 DECISION55, DECISION60). 단추 글은 카드 응답에만 나간다.
 */
@Service
@RequiredArgsConstructor
public class LoginCards {

    private final BrowserLoginDriver driver;
    private final SavedLogins savedLogins;
    private final LoginWaits waits;


    /** 진행 기록 없이 멈춘 탭을 판정한 카드다. 아직 제출하지 않은 로그인 화면이면 기억한 간편 로그인을 더한다. */
    LoginCardState fresh(Long userId, String stuckTab) {
        Optional<LoginForm> form = driver.inspect(userId, stuckTab);
        if (form.isEmpty()) {
            return new LoginCardState("", "", LoginStep.UNKNOWN, List.of(), null, stuckTab);
        }
        String host = form.get().host();
        String site = LoginSites.site(host).orElse(host);
        LoginStep step = form.get().step(LoginForm.Progress.FRESH);
        LoginCardState state = new LoginCardState(site, LoginSites.name(site), step, form.get().cardFields(step), null, stuckTab);
        return offer(userId, site, state, form.get(), false, List.of(), false);
    }


    /**
     * 로그인을 마친 카드의 멈춘 탭과 그 사이트의 로그인을 기다리던 탭({@link LoginWaits})을 새로 고친다. 멈춘 탭에는 로그인 전 화면이 남아 있어, 그대로
     * 두면 이어 가는 실행이 옛 로그인 칸을 읽고 다시 로그인 화면으로 본다. 저장한 로그인으로 다시 로그인한 뒤의 새로 고침과 같다. 멈춘 탭이 로그인 탭을
     * 열 때의 주소({@code startUrl})에 그대로 있을 때만 새로 고친다. 그사이 사람이 그 탭에서 다른 화면(결제 등)으로 갔으면 입력을 지우지 않게 두고, 멈춘
     * 탭을 모르거나 없어졌어도 아무것도 하지 않는다. 이미 작업 탭을 다시 열었으면 기다리던 다른 탭만 새로 고친다. 던지지 않는다.
     */
    void reloadStuck(Long userId, String site, LoginTab tab, boolean reloadStuck) {
        String stuck = tab == null ? null : tab.stuckTab();
        if (reloadStuck && stuck != null && tab.startUrl() != null) {
            waits.reloadAt(userId, stuck, tab.startUrl());
        }
        waits.reload(userId, site, stuck);
    }


    /**
     * 판정 식 카드에 기억한 방식이나 선택지를 더한다. 단계가 아이디와 비밀번호나 아이디이거나 아직 제출하지 않은 글자 칸 없는 화면일 때만이다.
     *
     * @param submitted 이 로그인 흐름에서 이미 제출했는가
     * @param found 카드에 보인 판단의 간편 로그인 선택지
     * @param ignoreMethod 기억한 방식과 같은 글의 단추를 이 흐름에서 찾지 못했다. 방식을 모르는 것처럼 선택지를 다시 보인다(스펙 REQ21)
     */
    LoginCardState offer(Long userId, String site, LoginCardState state, LoginForm form, boolean submitted, List<LoginCardState.Choice> found,
        boolean ignoreMethod) {
        boolean screenStep = state.step() == LoginStep.CREDENTIALS || state.step() == LoginStep.USERNAME || (!submitted && form.fields().isEmpty());
        return screenStep ? offer(userId, site, state, form.url(), found, ignoreMethod) : state;
    }


    /**
     * 카드에 간편 로그인 선택지나 기억한 방식을 더한다. 공개 웹 주소가 아니면 더하지 않는다. 그 사이트의 방식이 사이트 자체 아이디면
     * 그대로, 간편 로그인이면 그 방식을, 모르면 판단이 고른 간편 로그인 단추가 있을 때 선택지를 더한다(스펙 DECISION60).
     *
     * @param url 그 화면의 주소
     * @param found 판단이 고른 간편 로그인 선택지
     * @param ignoreMethod 기억한 방식과 같은 글의 단추를 이 흐름에서 찾지 못했다. 방식을 모르는 것처럼 선택지를 다시 보인다(스펙 REQ21)
     */
    LoginCardState offer(Long userId, String site, LoginCardState state, String url, List<LoginCardState.Choice> found, boolean ignoreMethod) {
        if (BrowserTabControl.nonPublicAddress(url)) {
            return state;
        }
        Optional<LoginMethod> method = savedLogins.method(userId, site).filter(known -> !ignoreMethod || known.kind() == LoginMethod.Kind.SITE);
        if (method.isPresent()) {
            LoginMethod known = method.get();
            return known.kind() == LoginMethod.Kind.SITE ? state : state.withMethod(method(known.name(), known.label()));
        }
        return found.isEmpty() ? state : state.withProviders(found);
    }


    /**
     * 기억한 간편 로그인의 선택지다. 화면 요소가 아닌 그 사이트에 기억한 방식이라, 번호는 글로만 만든다. 고르면 서버가 이 번호를 그 사이트의 기억한 방식과
     * 다시 맞춰 보고 같은 글의 단추를 누른다.
     */
    static LoginCardState.Choice method(String name, String label) {
        return new LoginCardState.Choice(Sha256.hex16("method\n" + name + "\n" + label), name, label);
    }


    /** 원격 화면을 저장 없이 마친 끝이다. 뒤이은 카드 닫기가 휴대폰 승인 완료로 보고 저장하지 않게 표시한다. */
    static LoginCardState unsaved(LoginEntry entry) {
        entry.unsaved = true;
        return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.DONE, List.of(), null, null);
    }


    /**
     * 원격 화면을 여는 때에 카드가 넣을 칸을 찾지 못한 화면이었는지 적어 둔다. 카드로 아무것도 넣지 않고 처음 여는 화면만 본다. 판단이 정한 단계가 없으면 판정 식
     * 카드로 본다.
     */
    void noteScreen(LoginEntry entry, Long userId, String stuckTab) {
        if (entry.tab == null && entry.watch == null) {
            LoginStep shown = entry.step != null ? entry.step : fresh(userId, stuckTab).step();
            entry.screenWithoutFields = shown == LoginStep.UNKNOWN;
        }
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
        boolean known = entry.finished || entry.step == LoginStep.SETTLED || entry.step == LoginStep.DONE || entry.step == LoginStep.UNKNOWN
            || entry.step == LoginStep.NOT_LOGIN;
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


    /**
     * 사람이 원격 화면에서 "다 했어요" 를 누른 뒤 저장할지, 다시 넣어 달라고 할지, 저장 없이 끝낼지를 정한다({@link BrowserLogins#done} 의 나머지,
     * 설계 「PR2 저장」 의 원격 화면 예외). 진행 기록의 잠금을 쥔 쪽이 부른다. 받은 값이 있고 로그인 칸이 남지 않았으면 저장하고, 값이 없고 저장할 수 있으면 다시 넣는 칸을 보이며, 그 밖에는 저장 없이 끝낸다.
     *
     * @param judged 로그인 탭을 다시 판정한 것. 판정 식이 읽었거나 간편 로그인이 끝났다
     * @param ended 간편 로그인이 끝났는가
     * @param saveable 저장할 수 있는가
     * @param finish 로그인을 마치고 저장하는 일
     */
    static LoginCardState screenDone(LoginEntry entry, Judged judged, boolean ended, boolean saveable, Consumer<LoginEntry> finish) {
        LoginCredentials got = entry.captured.getAndSet(null);
        // 새 비밀번호 화면(비밀번호 바꾸기, 가입)으로 끝났으면 카드 입력처럼 저장하지 않고 다시 묻지도 않는다
        LoginForm form = judged.form();
        entry.newPassword |= form != null && form.newPassword();
        // 카드가 보일 칸이 없어도 비밀번호나 인증번호 칸이 남은 화면(보안문자가 더해진 화면)은 로그인이 끝나지 않은 것으로 본다
        boolean login = !ended && (form.count("password") > 0 || form.count("code") > 0 || !form.cardFields(judged.step()).isEmpty());
        if (entry.newPassword) {
            Optional.ofNullable(got).ifPresent(LoginCredentials::wipe);
            return unsaved(entry);
        }
        if (got != null && !login) {
            // 아이디를 먼저 받는 사이트에서 비밀번호 단계만 화면으로 마치면 감지한 아이디가 비어 있다. 카드로 앞서 넣은 아이디를 둔다
            if (got.username().length > 0) {
                entry.username = LoginEntry.replace(entry.username, got.username());
            }
            entry.password = LoginEntry.replace(entry.password, got.password());
            got.wipe();
            finish.accept(entry);
            return state(entry, null);
        }
        Optional.ofNullable(got).ifPresent(LoginCredentials::wipe);
        if (!login && entry.step == LoginStep.SETTLED && entry.password != null) {
            // 카드로 넣어 휴대폰 승인을 기다리던 로그인을 화면으로 마쳤다. 「로그인을 마쳤어요」 처럼 카드로 넣은 값을 저장한다
            finish.accept(entry);
            return state(entry, null);
        }
        // 카드가 넣을 칸을 찾지 못한 화면(보안 키패드)은 저장할 값이 처음부터 없다. 다시 넣어 달라고 하지 않는다
        if (login || !saveable || entry.screenWithoutFields) {
            return unsaved(entry);
        }
        entry.reenter = true;
        return reenter(entry);
    }
}
