package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.List;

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
 * {@code account}, {@code request})다. {@code siteMessage} 는 {@code REJECTED} 의 사이트 문구나 {@code RETURNED} 의 창 글이고 넣은 값으로 가린 요약에서
 * 꺼낸다. {@code saved} 는 이 진행 기록이 받은 값을 확인 안 됨으로 저장했으면 {@code unverified} 다(설계 「PR11 접힌 줄과 서버 단계」 의 카드 상태의 새 칸).
 * {@code seen} 은 사람이 풀어야 하는 화면({@code UNKNOWN})에 무엇이 떴는지를 판단 모델이 쓴 20자 안의 말이다. 없으면 null 이다.
 */
public record LoginCardState(
    String site, String siteName, LoginStep step, List<String> fields, String notice, String tab, LoginApproval approval, List<Choice> providers,
    Provider provider, Choice method, String screen, List<CodeRequest> codeRequests, String question, Captcha captcha, Consent consent,
    List<Account> accounts, String working, String siteMessage, String saved, String seen) {


    public static final String PRIMARY = "primary";
    public static final String SECONDARY = "secondary";

    public LoginCardState {
        fields = List.copyOf(fields);
        providers = List.copyOf(providers);
        codeRequests = List.copyOf(codeRequests);
        accounts = accounts == null ? List.of() : List.copyOf(accounts);
        if (screen == null) {
            screen = step == LoginStep.UNKNOWN || step == LoginStep.NOT_LOGIN || step == LoginStep.REJECTED || step == LoginStep.RETURNED ? PRIMARY
                : SECONDARY;
        }
    }


    /** 누른 종류, 사이트 문구, 저장 표시가 없는 카드다. */
    public LoginCardState(
        String site, String siteName, LoginStep step, List<String> fields, String notice, String tab, LoginApproval approval, List<Choice> providers,
        Provider provider, Choice method, String screen, List<CodeRequest> codeRequests, String question, Captcha captcha, Consent consent,
        List<Account> accounts) {
        this(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha, consent, accounts,
            null, null, null, null);
    }


    /** 탭 번호를 비운 카드다. 응답은 이 값으로 낸다. 웹은 탭 번호 없이 지금 화면을 연다(docs/features/browser/browser-single-screen/design.md 의 「원격 화면」). */
    public LoginCardState withoutTab() {
        return new LoginCardState(site, siteName, step, fields, notice, null, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, seen);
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
            consent, accounts, working, siteMessage, saved, seen);
    }


    /** 기억한 간편 로그인을 더한 카드다. 선택지는 비운다. */
    public LoginCardState withMethod(Choice remembered) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, List.of(), provider, remembered, screen, codeRequests, question,
            captcha, consent, accounts, working, siteMessage, saved, seen);
    }


    /** 화면 단추의 무게를 바꾼 카드다. */
    public LoginCardState withScreen(String weight) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, weight, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, seen);
    }


    /** 인증번호 요청 단추, 보안 질문 글, 그림 글자를 더한 카드다. */
    public LoginCardState withSteps(List<CodeRequest> requests, String asked, Captcha picture) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, requests, asked, picture,
            consent, accounts, working, siteMessage, saved, seen);
    }


    /** 동의 안내와 계정 항목을 더한 카드다. */
    public LoginCardState withConsent(Consent shown, List<Account> items) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            shown, items, working, siteMessage, saved, seen);
    }


    /** 사람이 누른 일을 서버가 하는 동안의 접힌 카드다. 칸과 단추가 없다. */
    public LoginCardState asWorking(String kind) {
        return new LoginCardState(site, siteName, LoginStep.WORKING, List.of(), null, tab, null, List.of(), provider, null, SECONDARY, List.of(), null,
            null, null, List.of(), kind, null, null, null);
    }


    /** 안내를 바꾼 카드다. */
    public LoginCardState withNotice(String text) {
        return new LoginCardState(site, siteName, step, fields, text, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, seen);
    }


    /** 사람이 풀어야 하는 화면에 무엇이 떴는지를 더한 카드다. 판단 모델이 쓴 20자 안의 말이고 화면 값은 들지 않는다. */
    public LoginCardState withSeen(String what) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, siteMessage, saved, what);
    }


    /** 사이트 문구와 저장 표시를 더한 카드다. */
    public LoginCardState withSite(String message, String savedAs) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, providers, provider, method, screen, codeRequests, question, captcha,
            consent, accounts, working, message, savedAs, seen);
    }


    /**
     * 간편 로그인 선택지 하나다. {@code id} 는 고를 때 보내는 번호, {@code name} 은 제공자 사이트의 이름표, {@code label} 은 화면의 단추 글이다. 서버는
     * 번호로 판단이 고른 단추를 찾아 누른다.
     */
    public record Choice(String id, String name, String label) {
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

    /** 고른 간편 로그인의 계정 사이트와 그 이름, 고른 단추에서 뗀 이름이다. */
    public record Provider(String site, String siteName, String name) {
    }
}
