package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 로그인 카드가 그릴 상태다. 칸 뜻은 docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」 가 갖는다. 값은 없고, 문구는 웹이
 * 단계와 {@code notice} 로 정한다(설계 DECISION19). {@code tab} 은 원격 화면으로 열 탭이고 응답에서는 비운다({@link #withoutTab()}). {@code approval} 은 휴대폰 앱 승인 화면을 읽은
 * 것이고 승인 화면이 아니면 null 이다(설계 「PR6 승인 화면 읽기」). {@code providers} 는 로그인 화면의 간편 로그인 단추이고 고를 때 그 번호를 보낸다.
 * {@code provider} 는
 * 고른 간편 로그인으로 넘어간 계정 사이트다. 계정 로그인 칸을 보이는 동안만 있다(설계 「PR7 간편 로그인 단추 알아보기」, 「PR7 고른 단추와 새 탭, 팝업」).
 * {@code method} 는 그 사이트에 기억한 간편 로그인이고, 있으면 선택지 대신 이것을 보이며 웹이 한 번 고른다(설계 「PR7 로그인 방식 저장」 의 기억한 방식의 카드).
 * {@code screen} 은 "화면 열기" 단추의 무게다. {@code primary} 면 큰 기본 단추, {@code secondary} 면 맨 아래 작은 글 단추이고, 정하지
 * 않으면 {@code UNKNOWN} 과 {@code NOT_LOGIN} 이 {@code primary} 다(설계 「PR8 단계와 카드」). {@code codeRequests} 는 인증번호를 보내 달라는
 * 화면의 단추이고 사람이 고르면 {@code action} 입구로 누른다. {@code question} 은 보안 질문 글, {@code captcha} 는 서버가 자른 그림 글자 보안문자다
 * (설계 「PR8 2단계 인증 요청」, 「PR8b 카드가 받는 단계 넓히기」). {@code consent} 는 제공자의 정보 제공 동의 안내와 허용 단추 번호, {@code accounts}
 * 는 계정 고르기 화면의 계정 항목이고 사람이 고르면 그 번호로 {@code action} 입구를 부른다(설계 「PR9 동의와 계정 고르기」). 화면 글과 그림은 이 응답에만 나간다.
 * {@code working} 은 {@code WORKING} 일 때 사람이 누른 종류({@code credentials}, {@code code}, {@code answer}, {@code provider}, {@code consent},
 * {@code account}, {@code request})다. {@code siteMessage} 는 {@code REJECTED} 의 사이트 문구이고 넣은 값으로 가린 요약에서 꺼낸다. {@code humanMethod} 는 {@code HUMAN} 이면 판단이 쓴 사람 할 일의 방식(예: 휴대폰 앱 승인, 퍼즐)을 넣은 값으로 가린 것이고 그 밖에는 null 이다.
 * {@code humanTitle} 은 {@code HUMAN} 이면 판단이 고른 그 화면의 이름 글(예: 이미 가입한 계정이 있어요)을 넣은 값으로 가린 요약에서 꺼낸 것이고, 고르지
 * 않았거나 그 밖에는 null 이다. 카드 제목이 화면 글 그대로 무엇이 떴는지를 보인다. {@code choices} 는 승인 화면 밖의 사람 할 일에서 판단이 고른 화면
 * 단추(금지 쓰임 제외)이고 사람이 고르면 {@code action} 입구로 누른다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」).
 * {@code HUMAN}, {@code NOT_LOGIN}, {@code CAPTCHA} 면 판단이 쓴 안내 한 줄(그림 보안문자면 화면의 물음을 옮긴 글)을 넣은 값으로 가린 것이다. {@code saved} 는 이 진행 기록이 받은 값을 확인 안 됨으로 저장했으면 {@code unverified} 다(설계 「PR11 접힌 줄과 서버 단계」 의 카드 상태의 새 칸).
 * {@code unpressed} 는 사람이 고른 간편 로그인 단추를 누르지 못했으면 그 방식의 이름이고, 아니면 null 이며 응답에서 뺀다.
 * {@code hint} 는 카드에 덧붙이는 안내({@link LoginCardMarks#CHECKING}, {@link LoginCardMarks#NOT_DONE}, {@link LoginCardMarks#NOT_ACCEPTED})이고 없으면 null 이며
 * 응답에서 뺀다. 웹은 모르는 값을 안내 없이 그리므로 {@code notice} 나 {@code working} 의 새 값과 달리 앞 버전의 웹에서도 카드가 그려진다.
 * {@code refusedReason} 은 사람이 낸 값을 사이트에 넣지 않은 까닭의 code({@link RefusedReason#SITE_CHANGED})이고, 아니면 null 이며 응답에서 뺀다.
 * {@code refusedSite} 는 그때 로그인 화면이 옮겨 가 있던 등록 도메인이고, 까닭이 없으면 null 이며 응답에서 뺀다.
 * {@code valueSaving} 은 이 로그인의 값을 저장하는지이고 응답으로 나갈 때 붙인다({@link ValueSavingState}).
 * {@code ways} 는 로그인 방법 고르기이고 방법이 하나뿐이면 null 이며 응답에서 뺀다({@link LoginWays}).
 */
public record LoginCardState(
    String site, String siteName, LoginStep step, List<String> fields, String notice, String tab, LoginApproval approval, List<Choice> providers,
    Provider provider, Choice method, String screen, List<CodeRequest> codeRequests, String question, Captcha captcha, Consent consent,
    List<Account> accounts, String working, String siteMessage, String saved, String humanMethod, String humanTitle,
    List<LoginApproval.Action> choices, @JsonInclude(JsonInclude.Include.NON_NULL) String faviconDataUri,
    @JsonInclude(JsonInclude.Include.NON_NULL) String publicSiteName, @JsonInclude(JsonInclude.Include.NON_NULL) String unpressed,
    @JsonInclude(JsonInclude.Include.NON_NULL) String hint,
    @JsonInclude(JsonInclude.Include.NON_NULL) String refusedReason, @JsonInclude(JsonInclude.Include.NON_NULL) String refusedSite,
    @JsonInclude(JsonInclude.Include.NON_NULL) ValueSavingState valueSaving, @JsonInclude(JsonInclude.Include.NON_NULL) LoginWays ways) {


    public static final String PRIMARY = "primary";
    public static final String SECONDARY = "secondary";

    /** 입력과 저장에 쓰는 사이트를 바꾸지 않고 이름표의 등록 도메인을 화면에 준다. */
    @JsonProperty("markSite")
    public String markSite() {
        return LoginSites.markSite(site);
    }


    public LoginCardState {
        // 로그인 호스트를 벗어났다는 판정 식 표시는 판단을 부를 차례일 뿐 카드 단계가 아니다. 판단을 받지 못했으면 원격 화면을 권한다
        if (step == LoginStep.LEFT) {
            step = LoginStep.UNKNOWN;
        }
        fields = List.copyOf(fields);
        providers = List.copyOf(providers);
        codeRequests = List.copyOf(codeRequests);
        accounts = accounts == null ? List.of() : List.copyOf(accounts);
        choices = choices == null ? List.of() : List.copyOf(choices);
        if (screen == null) {
            screen = step == LoginStep.UNKNOWN || step == LoginStep.NOT_LOGIN || step == LoginStep.REJECTED ? PRIMARY : SECONDARY;
        }
    }


    /** 사이트 표시를 고르기 전의 카드다. */
    public LoginCardState(
        String site, String siteName, LoginStep step, List<String> fields, String notice, String tab, LoginApproval approval, List<Choice> providers,
        Provider provider, Choice method, String screen, List<CodeRequest> codeRequests, String question, Captcha captcha, Consent consent,
        List<Account> accounts, String working, String siteMessage, String saved, String humanMethod, String humanTitle,
        List<LoginApproval.Action> choices) {
        this(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha, consent, accounts,
            working, siteMessage, saved, humanMethod, humanTitle, choices, null, null, null, null, null, null, null, null);
    }


    /**
     * 확인한 공개 이름과 그림을 붙인다. {@code siteName} 은 이름표나 등록 도메인을 유지하고, 공개 이름은 {@code publicSiteName} 으로만 내보낸다. 웹은
     * {@code publicSiteName} 이 있으면 그 이름으로 부른다. 그 이름이 {@code siteName} 과 같으면 칸을 생략한다.
     */
    public LoginCardState withDisplay(String name, String icon, Provider shownProvider) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, shownProvider, method, screen, codeRequests, question,
            captcha, consent, accounts, working, siteMessage, saved, humanMethod, humanTitle, choices, icon, publishedName(name, siteName), unpressed, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 확인한 공개 이름이다. 이름표나 등록 도메인({@code siteName})과 같거나 없으면 null 이라 응답에서 빠진다. */
    public static String publishedName(String shown, String label) {
        if (shown == null || shown.isBlank() || shown.equals(label)) {
            return null;
        }
        return shown;
    }


    /** 저장할 값을 다시 받는 카드인가. 끝난 단계({@code DONE})여도 값을 받을 때까지 카드를 닫지 않는다. */
    public boolean asksAgain() {
        return LoginCardMarks.REENTER.equals(notice);
    }


    /** 누른 종류, 사이트 문구, 저장 표시가 없는 카드다. */
    public LoginCardState(
        String site, String siteName, LoginStep step, List<String> fields, String notice, String tab, LoginApproval approval, List<Choice> providers,
        Provider provider, Choice method, String screen, List<CodeRequest> codeRequests, String question, Captcha captcha, Consent consent,
        List<Account> accounts) {
        this(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha, consent, accounts,
            null, null, null, null, null, List.of());
    }


    /** 계정 사이트만 바꾼 카드다. */
    public LoginCardState withProvider(Provider opened) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, opened, method, screen, codeRequests, question,
            captcha, consent, accounts, working, siteMessage, saved, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 탭 번호를 비운 카드다. 응답은 이 값으로 낸다. 웹은 탭 번호 없이 지금 화면을 연다(docs/features/browser/browser-single-screen/design.md 의 「원격 화면」). */
    public LoginCardState withoutTab() {
        return new LoginCardState(site, siteName, step, fields, notice, null, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 동의 안내와 계정 항목이 없는 카드다. */
    public LoginCardState(
        String site, String siteName, LoginStep step, List<String> fields, String notice, String tab, LoginApproval approval, List<Choice> providers,
        Provider provider, Choice method, String screen, List<CodeRequest> codeRequests, String question, Captcha captcha) {
        this(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha, null, List.of());
    }


    /** 인증번호 요청 단추, 보안 질문, 그림 글자가 없는 카드다. */
    public LoginCardState(
        String site, String siteName, LoginStep step, List<String> fields, String notice, String tab, LoginApproval approval, List<Choice> providers,
        Provider provider, Choice method, String screen) {
        this(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, List.of(), null, null);
    }


    /** 화면 단추의 무게를 따로 정하지 않은 카드다. */
    public LoginCardState(
        String site, String siteName, LoginStep step, List<String> fields, String notice, String tab, LoginApproval approval, List<Choice> providers,
        Provider provider, Choice method) {
        this(site, siteName, step, fields, notice, tab, approval, providers, provider, method, null);
    }


    /** 승인 화면이 아닌 카드다. */
    public LoginCardState(String site, String siteName, LoginStep step, List<String> fields, String notice, String tab) {
        this(site, siteName, step, fields, notice, tab, null);
    }


    /** 간편 로그인 선택지와 계정 사이트가 없는 카드다. */
    public LoginCardState(String site, String siteName, LoginStep step, List<String> fields, String notice, String tab, LoginApproval approval) {
        this(site, siteName, step, fields, notice, tab, approval, List.of(), null, null);
    }


    /** 간편 로그인 선택지를 더한 카드다. */
    public LoginCardState withProviders(List<Choice> found) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, found, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 기억한 간편 로그인을 더한 카드다. 선택지는 비운다. */
    public LoginCardState withMethod(Choice remembered) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, List.of(), provider, remembered, screen, codeRequests, question,
            captcha, consent, accounts, working, siteMessage, saved, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 화면 단추의 무게를 바꾼 카드다. */
    public LoginCardState withScreen(String weight) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, weight, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 인증번호 요청 단추, 보안 질문 글, 그림 글자를 더한 카드다. */
    public LoginCardState withSteps(List<CodeRequest> requests, String asked, Captcha picture) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, requests, asked, picture,
            consent, accounts, working, siteMessage, saved, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 동의 안내와 계정 항목을 더한 카드다. */
    public LoginCardState withConsent(Consent shown, List<Account> items) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            shown, items, working, siteMessage, saved, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 사람이 누른 일을 서버가 하는 동안의 접힌 카드다. 칸과 단추가 없다. */
    public LoginCardState asWorking(String kind) {
        return new LoginCardState(site, siteName, LoginStep.WORKING, List.of(), null, tab, null, List.of(), provider, null, SECONDARY, List.of(), null,
            null, null, List.of(), kind, null, null, null, null, List.of(), faviconDataUri, publicSiteName, null, null, null, null, null, null);
    }


    /** 안내를 바꾼 카드다. */
    public LoginCardState withNotice(String text) {
        return new LoginCardState(site, siteName, step, fields, text, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 사람이 할 일({@code HUMAN})의 방식을 더한 카드다. 판단이 쓴 자유 글을 넣은 값으로 가린 것이고 카드 제목이 "무엇이 떴는지" 로 쓴다. */
    public LoginCardState withHumanMethod(String way) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, way, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 사람이 할 일({@code HUMAN})이 남은 화면의 이름 글을 더한 카드다. 판단이 고른 화면 글을 넣은 값으로 가린 것이다. */
    public LoginCardState withHumanTitle(String name) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, humanMethod, name, choices, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 판단이 고른 화면 단추를 사람이 고를 단추로 더한 카드다. 승인 화면 밖의 사람 할 일과 물음에서 쓴다. 누르면 {@code action} 입구로 같은 단추를 누른다. */
    public LoginCardState withChoices(List<LoginApproval.Action> found) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, humanMethod, humanTitle, found, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 고른 간편 로그인 단추를 누르지 못했다는 안내를 더한 카드다. 선택지와 칸은 그대로 두고 "화면 열기" 를 큰 단추로 둔다. */
    public LoginCardState withUnpressed(String name) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, PRIMARY, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, name, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 덧붙이는 안내를 바꾼 카드다. */
    public LoginCardState withHint(String text) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, text, refusedReason, refusedSite, valueSaving, ways);
    }


    /** 사람이 낸 값을 넣지 않은 까닭을 더한 카드다. 칸과 단추, 화면 단추의 무게는 그대로 둔다. */
    public LoginCardState withRefusedReason(String reason, String movedTo) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, hint, reason, movedTo, valueSaving, ways);
    }


    /** 이 로그인의 값을 저장하는지를 붙인 카드다. 저장하지 않으면 확인 안 됨으로 저장한다는 표시도 뺀다. */
    public LoginCardState withValueSaving(ValueSavingState saving) {
        String kept = ValueSavingState.SAVED.equals(saving.state()) ? saved : null;
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, kept, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, saving, ways);
    }


    /** 로그인 방법 고르기를 더한 카드다. */
    public LoginCardState withWays(LoginWays found) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, valueSaving, found);
    }


    /** 사이트 문구와 저장 표시를 더한 카드다. */
    public LoginCardState withSite(String message, String savedAs) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, message, savedAs, humanMethod, humanTitle, choices, faviconDataUri, publicSiteName, unpressed, hint, refusedReason, refusedSite, valueSaving, ways);
    }


    /**
     * 간편 로그인 선택지 하나다. {@code id} 는 고를 때 보내는 번호, {@code name} 은 제공자 사이트의 이름표, {@code label} 은 화면의 단추 글이다. 서버는
     * 번호로 판단이 고른 단추를 찾아 누른다. {@code site} 는 판단이 정한 제공자 등록 도메인이고 화면이 이 도메인으로 로고를 찾는다. 정하지 못했으면
     * null 이다.
     */
    public record Choice(String id, String name, String label, String site) {
    }

    /** 인증번호 요청 단추 하나다. {@code resend} 면 서버가 이미 누른 단추라 카드는 "다시 보내기" 로 보인다. */
    public record CodeRequest(String id, String label, boolean resend) {
    }

    /** 그림 글자 보안문자다. {@code image} 는 PNG data URL, {@code refresh} 는 "다른 그림" 단추의 번호이고 없으면 null 이다. */
    public record Captcha(String image, String refresh) {
    }

    /**
     * 정보 제공 동의 안내다. {@code items} 는 화면이 알려 줄 정보로 적은 항목 글, {@code allow} 는 허용 단추 번호다. 계정 고르기 화면은 항목을 누르는 것이
     * 동의라 {@code allow} 가 null 이다.
     */
    public record Consent(List<String> items, String allow) {

        public Consent {
            items = List.copyOf(items);
        }
    }

    /** 계정 고르기 화면의 계정 항목 하나다. {@code texts} 는 항목 안의 글 덩어리(이름, 이메일 등)다. */
    public record Account(String id, List<String> texts) {

        public Account {
            texts = List.copyOf(texts);
        }
    }

    /**
     * 고른 간편 로그인의 계정 사이트와 그 이름, 고른 단추에서 뗀 이름이다. {@code publicSiteName} 은 확인한 공개 이름이고 없으면 생략한다. {@code confirmSite} 는 {@code site} 가
     * 고른 단추의 서비스인지 확인하지 못해 카드가 실제 도메인을 보여야 하면 참이고, 아니면 생략한다.
     */
    public record Provider(String site, String siteName, String name, @JsonInclude(JsonInclude.Include.NON_NULL) String faviconDataUri,
        @JsonInclude(JsonInclude.Include.NON_NULL) String publicSiteName, @JsonInclude(JsonInclude.Include.NON_NULL) Boolean confirmSite) {

        public Provider(String site, String siteName, String name) {
            this(site, siteName, name, null, null, null);
        }


        public Provider(String site, String siteName, String name, String faviconDataUri) {
            this(site, siteName, name, faviconDataUri, null, null);
        }


        /** 실제 도메인을 보일지 정한 제공자다. */
        public Provider withConfirmSite(boolean confirm) {
            return new Provider(site, siteName, name, faviconDataUri, publicSiteName, confirm ? Boolean.TRUE : null);
        }


        /** 확인한 그림과 공개 이름을 붙인 제공자다. */
        public Provider withDisplay(String icon, String publicName) {
            return new Provider(site, siteName, name, icon, publicName, confirmSite);
        }
    }

    /** 사람이 낸 값을 사이트에 넣지 않은 까닭의 code 다. {@code refusedReason} 칸의 값 목록이고 계약의 enum 과 같다. */
    @NoArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class RefusedReason {

        /** 값을 받은 카드가 보이던 사이트와 지금 로그인 화면의 사이트가 달라 값을 넣지 않았다. */
        public static final String SITE_CHANGED = "site_changed";
    }
}
