package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.ReceivedLogin;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * 카드에서 고른 간편 로그인의 진행이다(docs/features/browser/in-chat-login/design.md 의 「PR7 고른 단추와 새 탭, 팝업」). 진행 기록
 * ({@link LoginEntry})이 갖고 그 잠금을 쥔 쪽만 바꾼다. 단추를 누른 뒤에만 있다.
 */
final class ProviderStage {
    /** 고른 단추의 글이다. 다시 요청은 같은 글의 단추를 다시 누른다. */
    final String label;
    /** 고른 단추에서 뗀 이름이다. 카드의 "○○ 계정으로 로그인" 에 쓴다. */
    final String name;
    /** 판단이 고른 단추에 정한 제공자의 등록 도메인이다. 모르면 null 이다(설계 DECISION41). */
    final String site;
    /** 누르기 직전 로그인 화면에 있던 간편 로그인 단추들이다. 끝나면 방식과 함께 목록에서 바꿀 고를 거리로 기록한다. */
    final List<LoginMethod.Option> options;
    /** 다시 요청에서 사이트가 응답하지 않아 로그인 탭을 처음 주소로 다시 열지 못했다. */
    boolean unanswered;
    /** 누르기 직전 로그인 탭 문서의 {@code timeOrigin} 이다. 사이트로 돌아온 새 문서를 알아본다. */
    final double pressOrigin;
    /** 사용자가 카드에 보인 제공자 선택지를 이번 흐름에서 직접 골랐는가. */
    final boolean userSelected;
    /** 로그인 탭이 연 팝업과 새 탭, 그 지킴이다. 끝나거나 카드가 닫히면 칸을 비우고 닫는다. */
    final Map<String, BrowserUsageHandle> popups = new LinkedHashMap<>();
    /** 계정 로그인 탭이다. 같은 탭이 계정 사이트로 옮겨 갔으면 로그인 탭과 같은 번호다. 찾기 전에는 null 이다. */
    volatile LoginTab account;
    /** 계정 로그인 탭의 사이트(등록 도메인)다. */
    String accountSite;
    /**
     * 계정 사이트마다 받은 값과 그 표시다. 열쇠가 저장할 줄이라, 계정 로그인 탭이 다른 등록 도메인으로 바뀌어도 앞에서 받은 값이 새 도메인의 줄로 가지 않는다. 10분을 세는
     * 점검이 잠금 없이 읽는다.
     */
    private final Map<String, AccountRow> accounts = new ConcurrentHashMap<>();
    /** 지금 계정 로그인 탭의 화면을 캐시와 서비스 워커 없이 새로 열었는가. 값 칸은 새로 연 화면에만 보인다. */
    boolean fresh;
    /** {@link #found} 의 화면을 계정 로그인 탭으로 둘 때 새로 여는가. */
    boolean foundReopens;
    /** 원래 사이트로 돌아오며 제공자 값을 한 번 분리했는가. 두 번째 복귀는 앞 표시를 덮지 않는다. */
    boolean separated;
    /** 제공자 계정에서 마지막으로 제출한 진행 횟수다. 이후 원래 사이트에서 새 입력을 받았는지 구분한다. */
    int accountSubmits;
    /** 계정 단계 없이 사이트 도메인에 남은 팝업을 값을 넣을 탭으로 삼았다. 간편 로그인이 아니라 그 팝업의 일반 로그인이다. */
    boolean sameSite;
    /** 닫을 때 로그인 탭이 연 늦은 팝업을 찾지 못했다(연 탭 읽기 실패). 그동안 잠금과 다시 닫기를 쥔다. */
    boolean lateUnchecked;
    /**
     * 계정 단계가 끝나 원래 사이트로 돌아온 탭이다(로그인 탭이나 사이트 도메인에 남은 팝업). 돌아오기 전에는 null 이다. 돌아온 뒤 끝은 이 탭 화면의 판단이
     * 정한다(docs/features/browser/in-chat-login/flow.md 의 「간편 로그인」).
     */
    LoginTab returned;
    /**
     * 돌아온 화면의 등록 도메인이다. 원래 사이트의 서비스 도메인({@link com.bifos.assistant.browser.login.domain.LoginSites#serviceSite}) 가운데 그 화면이
     * 든 것이고, 어디에도 들지 않으면 원래 사이트다. 돌아온 뒤 카드로 받은 값은 이 줄에만 넣고 저장한다. 돌아오기 전에는 null 이다.
     */
    String returnedSite;
    /** 계정 단계를 지나 원래 사이트로 돌아온 횟수다. 값을 낸 뒤 따라가는 동안 돌아왔다가 다시 계정 화면이 된 것을 알아보는 데 쓴다. */
    int returns;
    /** 카드 읽기와 고리가 마지막으로 고른 판단할 탭이다(로그인 탭이 연 살아 있는 가장 새 탭, 없으면 로그인 탭). 고르기 전에는 null 이다. */
    LoginTab current;
    /**
     * 카드 읽기의 판단이 제공자 화면이라고 답했지만 아직 계정 로그인 탭으로 두지 못한 탭과 그 화면의 호스트다. 단추를 누른 직후의 판단이 실패하면 생긴다. 다음
     * 카드 읽기가 계정 로그인 탭으로 두면({@link ProviderSteps#settle}) null 이 되고, 그전에는 카드가 이 호스트의 사이트만 보이고 값을 받지 않는다.
     */
    LoginTab found;
    /** 계정 로그인 탭에서 마지막으로 판단한 화면의 호스트다. 넘어가는 중인 화면은 적지 않는다. 카드가 보일 도메인을 이 주소로 정한다. */
    String screenHost;
    /** 간편 로그인 단추를 누른 뒤 사람이 원격 화면을 열었거나 다른 카드의 화면으로 입력했다. 그 뒤로는 사람이 진행한 로그인을 잃지 않게 서버가 탭을 다시 열지 않는다. */
    boolean screenUsed;
    /** 단추를 누르기 전에 사람이 원격 화면에 마지막으로 입력한 시각이다. 그 뒤로 달라졌으면 사람이 다른 화면에서 이 로그인을 직접 넣는 중일 수 있다. */
    Optional<Instant> inputBefore = Optional.empty();
    /** 이 흐름에서 계정 로그인 칸에 값을 넣었다. 저장값을 다시 넣지 않는다. */
    boolean filled;
    /** 사람이 카드에서 계정을 고른 흐름이라 저장값을 비밀번호만 묻는 화면에만 넣는다. */
    boolean passwordOnly;
    /** 계정 단계가 있었다. 다른 등록 도메인의 최상위 문서 요청을 봤거나 팝업이 1초 안에 닫혔다(설계 「계정 쪽이 이미 로그인돼 있을 때」). */
    boolean accountStep;
    /**
     * 계정 고르기에서 고른 항목 안 글 덩어리의 HMAC 이다. 고르지 않았으면 빈 목록이다. 로그인이 끝날 때 방식과 함께 사이트 줄에 기억한다(설계 「PR9 동의와 계정
     * 고르기」). 끝까지 가지 못한 고르기는 기억하지 않는다.
     */
    List<String> chosenAccount = List.of();


    /** 계정 사이트 하나의 자리다. 같은 사이트에서 받은 값끼리만 합친다. */
    static final class AccountRow {
        /** 값을 받은 화면의 등록 도메인이고 저장할 줄이다. */
        final String site;
        volatile ReceivedLogin login;
        /** 이 계정 사이트에 아이디나 비밀번호를 넣었다. */
        boolean typed;
        boolean saveable;
        /** 이 계정 사이트 줄의 저장값을 넣었다. */
        boolean savedUsed;


        private AccountRow(String site) {
            this.site = site;
        }


        /** 이 사이트의 화면에서 받은 값을 앞서 받은 값에 이어 둔다({@link ReceivedLogin#after}). 이제 받은 값으로 하는 로그인이라, 앞서 넣은 저장값이 확인됐다고 보지 않는다. */
        void receive(ReceivedLogin received, boolean newPassword) {
            if (received.password() == null && login != null && login.passed() && Arrays.equals(received.username(), login.username())) {
                // 앞서 그 계정으로 통과한 값이 있고, 다시 들른 계정 화면에는 같은 아이디만 냈다. 통과한 값을 그대로 둔다
                return;
            }
            if (received.refused() && login != null && login.passed() && !login.covers(received)) {
                // 다시 들른 계정 화면이 받지 않은 값은 앞서 통과한 값과 다르다. 통과한 값을 그대로 둔다
                return;
            }
            ReceivedLogin joined = received.after(login);
            wipe();
            savedUsed = false;
            login = joined;
            saveable = !newPassword && joined.whole();
        }


        /** 이 사이트가 그 값을 틀렸다고 했다. 앞서 통과한 값과 같으면 바로 틀림으로 적는다. 뒤에 다른 값을 내도 틀렸다고 나온 값이 통과한 값으로 남지 않는다. */
        void wrong(ReceivedLogin refused) {
            if (login != null && login.covers(refused)) {
                ReceivedLogin before = login;
                login = before.answered(ReceivedLogin.State.WRONG);
                before.wipe();
            }
        }


        /** 통과해 저장할 수 있는 값이 있는가. 받은 화면의 호스트가 저장할 줄의 사이트 밖이면 저장하지 않는다. */
        boolean storable() {
            return login != null && saveable && login.passed() && LoginSites.belongs(login.host(), site);
        }


        void wipe() {
            Optional.ofNullable(login).ifPresent(ReceivedLogin::wipe);
            login = null;
        }
    }


    /** 그 계정 사이트에서 받은 값을 두는 자리다. 없으면 만든다. */
    AccountRow row(String accountRowSite) {
        return accounts.computeIfAbsent(accountRowSite, AccountRow::new);
    }


    /** 계정 사이트에서 받은 값을 받은 사이트의 자리에 둔다. */
    void receive(ReceivedLogin received, boolean newPassword) {
        AccountRow row = row(received.site());
        row.receive(received, newPassword);
        row.typed = true;
    }


    /** 그 계정 사이트의 자리에 있는 값이다. 없으면 null 이다. */
    ReceivedLogin received(String site) {
        AccountRow row = accounts.get(site);
        return row == null ? null : row.login;
    }


    /** 그 값을 낸 아이디까지 붙인 사본이다. 비밀번호만 냈으면 그 계정 사이트의 자리에 있는 아이디를 잇는다. */
    ReceivedLogin withAccountUsername(ReceivedLogin submitted) {
        AccountRow row = accounts.get(submitted.site());
        return submitted.after(submitted.username() == null && row != null ? row.login : null);
    }


    /** 계정 사이트에서 받아 둔 값들이다. */
    Stream<ReceivedLogin> received() {
        return rows().stream().map(row -> row.login).filter(Objects::nonNull);
    }


    /** 그 때보다 먼저 받은 값만 지운다. */
    void wipeOutlived(Instant cutoff) {
        accounts.values().stream().filter(row -> row.login != null && row.login.before(cutoff)).forEach(AccountRow::wipe);
    }


    /** 이 흐름에서 계정 로그인 탭이 거친 계정 사이트들의 자리다. */
    Collection<AccountRow> rows() {
        return List.copyOf(accounts.values());
    }


    /** 이 흐름에서 계정 로그인 탭이 거친 계정 사이트인가. 지금 계정 사이트를 포함한다. */
    boolean isAccount(String candidate) {
        return candidate != null && (candidate.equals(accountSite) || accounts.containsKey(candidate));
    }


    /** 계정 사이트에서 받아 둔 값이 있는가. */
    boolean holdsValues() {
        return accounts.values().stream().anyMatch(row -> row.login != null);
    }


    /** 이 흐름에서 계정 사이트에 아이디나 비밀번호를 넣었는가. */
    boolean typed() {
        return accounts.values().stream().anyMatch(row -> row.typed);
    }


    void wipeValues() {
        accounts.values().forEach(AccountRow::wipe);
    }


    ProviderStage(LoginMethod.Option chosen, List<LoginMethod.Option> options, double pressOrigin, boolean userSelected) {
        this.label = chosen.label();
        this.name = chosen.name();
        this.site = chosen.site();
        this.options = List.copyOf(options);
        this.pressOrigin = pressOrigin;
        this.userSelected = userSelected;
    }


    /** 같은 단추를 고른, 아직 계정 단계에 가지 않은 진행이다. 팝업을 닫은 뒤 닫힌 탭을 가리키는 칸이 없어 판단할 탭과 값을 넣는 탭이 로그인 탭이 된다. */
    ProviderStage atLoginTab() {
        ProviderStage stage = new ProviderStage(new LoginMethod.Option(name, label, site), options, pressOrigin, userSelected);
        stage.lateUnchecked = lateUnchecked;
        return stage;
    }


    /**
     * 사이트 줄에 기록할 방식이다. 고른 단추와 고를 때 화면에 있던 단추들, 이 흐름에서 고른 계정이다. 계정 고르기 없이 아이디와 비밀번호를 넣었으면 같은
     * 제공자의 지난 기억을 남기지 않게 표시한다(설계 「PR9 동의와 계정 고르기」).
     *
     * @param typed 이 흐름에서 아이디와 비밀번호를 넣어 제출했는가(카드, 원격 화면, 저장값)
     */
    LoginMethod method(boolean typed) {
        LoginMethod method = LoginMethod.provider(label, name, site, options).withAccount(chosenAccount);
        if (userSelected) {
            method = method.confirmedByUser();
        }
        return typed && chosenAccount.isEmpty() ? method.replacingAccount() : method;
    }


    /**
     * 판단에 알릴 누른 단추다. 알려 주지 않으면 판단은 다른 서비스로 로그인하는 중인지 몰라 그 서비스의 로그인 화면을 원래 사이트의 화면으로 본다. 알릴지는 계정
     * 사이트가 아니라 지금 판단하는 화면의 주소로 정한다. 확인된 제공자 화면에 있던 탭도 다른 도메인으로 옮겨 가면 다시 알린다. 원래 사이트의 주소면 계정 사이트가
     * 확인됐거나 이미 돌아온 뒤에는 알리지 않는다.
     *
     * @param entrySite 로그인하려는 원래 사이트
     * @param host 지금 판단하는 화면의 호스트
     */
    LoginMethod.Option pressed(String entrySite, String host) {
        if (sameSite && onSite(entrySite, host)) {
            return null;
        }
        boolean tell = onSite(entrySite, host) ? returned == null && (accountSite == null || siteUnconfirmed(accountSite))
            : (returned == null && accountSite == null) || siteUnconfirmed(site(host));
        return tell ? new LoginMethod.Option(name, label, pressedSite()) : null;
    }


    /** 그 호스트가 원래 사이트가 함께 쓰는 도메인({@link LoginSites#serviceSite})의 것인가. */
    private static boolean onSite(String entrySite, String host) {
        return LoginSites.serviceSite(entrySite, host).isPresent();
    }


    /** 그 호스트가 지금 계정 사이트가 함께 쓰는 도메인의 것인가. 계정 사이트를 아직 정하지 않았으면 거짓이다. */
    boolean onAccount(String host) {
        return LoginSites.serviceSite(accountSite, host).isPresent();
    }


    /** 그 호스트가 원래 사이트의 것도 지금 계정 사이트의 것도 아닌가. 호스트를 모르면 거짓이다. */
    boolean outside(String entrySite, String host) {
        return host != null && !host.isBlank() && !onSite(entrySite, host) && !onAccount(host);
    }


    /** 그 호스트가 원래 사이트의 것도 누른 서비스의 것도 아니라 서버가 주소를 확인하지 못했는가. 호스트를 모르면 거짓이다. */
    boolean unconfirmed(String entrySite, String host) {
        return host != null && !host.isBlank() && !onSite(entrySite, host) && siteUnconfirmed(site(host));
    }


    /** 이 흐름에서 누른 서비스의 것으로 확인된 계정 사이트를 거쳤는가. 확인되지 않은 주소와 함께 보면 확인된 곳에서 옮겨 간 것이다. */
    boolean confirmedOnce() {
        return accounts.keySet().stream().anyMatch(each -> !siteUnconfirmed(each));
    }


    /** 값을 넣는 탭이 계정 로그인 탭인데 캐시와 서비스 워커 없이 새로 연 화면이 아닌가. 그동안 아이디와 비밀번호를 받거나 넣지 않는다. */
    boolean notFresh() {
        return account != null && !sameSite && returned == null && !fresh;
    }


    /** 이미 원래 사이트로 돌아온 화면으로 둔 탭과 호스트인가. */
    boolean isReturned(String tab, String host) {
        return returned != null && returned.tab().equals(tab) && host.equals(returned.loginHost());
    }


    /** 그 호스트의 사이트를 카드에 보일 꼴이다. 원래 사이트의 도메인이면 제공자가 아니므로 null 이다. */
    LoginCardState.Provider opened(String entrySite, String host) {
        return onSite(entrySite, host) ? null : card(site(host));
    }


    private LoginCardState.Provider card(String opened) {
        return new LoginCardState.Provider(opened, LoginSites.name(opened), name).withConfirmSite(siteUnconfirmed(opened));
    }


    /** 그 호스트의 등록 도메인이다. 정하지 못하면 호스트 그대로다. */
    private static String site(String host) {
        return LoginSites.site(host).orElse(host);
    }


    /**
     * 그 사이트가 누른 단추의 서비스인지 서버가 확인하지 못했는가. 단추의 도메인을 모르거나, 그 사이트가 누른 서비스가 함께 쓰는 도메인
     * ({@link LoginSites#serviceDomains})이 아니면 참이다. 주소만 보고 화면의 뜻은 정하지 않는다.
     */
    private boolean siteUnconfirmed(String opened) {
        String expected = pressedSite();
        return expected == null || !LoginSites.serviceDomains(LoginSites.key(expected)).contains(LoginSites.key(opened));
    }


    /**
     * 카드에 보일 계정 사이트다. 아직 계정 로그인 탭으로 두지 못한 제공자 화면이 있으면 그 화면에 실제로 열린 주소의 사이트이고, 계정 로그인 탭이 다른 도메인으로
     * 옮겨 갔으면 마지막으로 판단한 화면의 사이트다. 계정 화면을 찾지 못했거나 원래 사이트로 돌아왔으면 null 이다.
     */
    LoginCardState.Provider shown(String entrySite) {
        String opened = found != null ? site(found.loginHost()) : account == null ? null : outside(entrySite, screenHost) ? site(screenHost) : accountSite;
        return opened == null || opened.isEmpty() || returned != null || onSite(entrySite, opened) ? null : card(opened);
    }


    /** 고른 단추의 서비스 도메인이다. 도메인 없이 저장된 옛 기록이면 이름표에서 이름으로 찾고, 없으면 null 이다. */
    private String pressedSite() {
        return site != null ? site : LoginSites.siteOfName(name).orElse(null);
    }


    /** 계정 단계를 거친 간편 로그인인가. 끝나면 사이트 줄에 방식을 기록한다(설계 「PR7 로그인 방식 저장」 의 언제 기록하나). */
    boolean viaAccount() {
        return !sameSite && (account != null || accountStep);
    }


    /** 계정 단계를 마치고 원래 사이트 화면으로 돌아왔는가. 돌아온 뒤에는 그 화면이 값을 넣는 탭이다. */
    boolean backOnSite() {
        return !sameSite && returned != null;
    }
}
