package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.List;

/**
 * 로그인 카드가 그릴 상태다. 칸 뜻은 docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」 가 갖는다. 값은 없고, 문구는 웹이
 * 단계와 {@code notice} 로 정한다(설계 DECISION19). {@code tab} 은 원격 화면으로 열 탭이다. {@code approval} 은 휴대폰 앱 승인 화면을 읽은
 * 것이고 승인 화면이 아니면 null 이다(설계 「PR6 승인 화면 읽기」). {@code options} 는 로그인 화면의 간편 로그인 단추이고, {@code provider} 는
 * 고른 간편 로그인으로 넘어간 계정 사이트다. 계정 로그인 칸을 보이는 동안만 있다(설계 「PR7 간편 로그인 단추 알아보기」, 「PR7 고른 단추와 새 탭, 팝업」).
 * {@code method} 는 그 사이트에 기억한 간편 로그인이고, 있으면 선택지 대신 이것을 보이며 웹이 한 번 고른다(설계 「PR7 로그인 방식 저장」 의 기억한 방식의 카드).
 * {@code screen} 은 "화면에서 직접 할게요" 단추의 무게다. {@code primary} 면 큰 기본 단추, {@code secondary} 면 맨 아래 작은 글 단추이고, 정하지
 * 않으면 {@code UNKNOWN} 과 {@code NOT_LOGIN} 이 {@code primary} 다(설계 「PR8 단계와 카드」).
 */
public record LoginCardState(
    String site, String siteName, LoginStep step, List<String> fields, String notice, String tab, LoginApproval approval, List<Option> options,
    Provider provider, Option method, String screen) {


    public static final String PRIMARY = "primary";
    public static final String SECONDARY = "secondary";

    public LoginCardState {
        fields = List.copyOf(fields);
        options = List.copyOf(options);
        if (screen == null) {
            screen = step == LoginStep.UNKNOWN || step == LoginStep.NOT_LOGIN ? PRIMARY : SECONDARY;
        }
    }


    /** 화면 단추의 무게를 따로 정하지 않은 카드다. */
    public LoginCardState(
        String site, String siteName, LoginStep step, List<String> fields, String notice, String tab, LoginApproval approval, List<Option> options,
        Provider provider, Option method) {
        this(site, siteName, step, fields, notice, tab, approval, options, provider, method, null);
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
    public LoginCardState withOptions(List<Option> found) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, found, provider, method, screen);
    }


    /** 기억한 간편 로그인을 더한 카드다. 선택지는 비운다. */
    public LoginCardState withMethod(Option remembered) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, List.of(), provider, remembered, screen);
    }


    /** 화면 단추의 무게를 바꾼 카드다. */
    public LoginCardState withScreen(String weight) {
        return new LoginCardState(site, siteName, step, fields, notice, tab, approval, options, provider, method, weight);
    }


    /** 간편 로그인 선택지 하나다. {@code name} 은 제공자 사이트의 이름표, {@code label} 은 화면의 단추 글이고 고르면 서버가 판단이 고른 같은 글의 단추를 누른다. */
    public record Option(String name, String label) {
    }

    /** 고른 간편 로그인의 계정 사이트와 그 이름, 고른 단추에서 뗀 이름이다. */
    public record Provider(String site, String siteName, String name) {
    }
}
