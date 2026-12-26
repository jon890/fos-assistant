package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.WayKind;
import java.util.List;
import java.util.Map;

/**
 * 판단 하나의 물음과 맥락이다. {@link #toString()} 은 가릴 값을 내지 않는다.
 *
 * @param userId 판단을 부른 사용자
 * @param originExecutionId 그 로그인 넘기기를 낸 실행. 없으면 판단하지 않는다
 * @param child 도는 실행 안에서 부르는가
 * @param question 물음의 종류
 * @param site 로그인하려는 사이트의 등록 도메인
 * @param providerSite 다른 서비스 계정으로 로그인하는 중이면 그 등록 도메인. 아니면 null 이다
 * @param previous 직전 카드 단계. 없으면 null 이다
 * @param submitted 우리가 값을 넣고 제출했는가
 * @param remembered 기억한 간편 로그인 단추의 글. 없으면 null 이다
 * @param held 진행 기록이 쥔 값. 요약에서 가린다
 * @param blocked 앞 고르기로 값을 넣지 못한 까닭. 없으면 null 이다
 * @param rememberedAccount 제공자 화면에서 사용자가 전에 고른 계정과 맞는 요소 번호
 * @param providerReturned 간편 로그인 계정 단계에서 원래 사이트로 돌아왔는가
 * @param loginRequested 비서가 이 일에 로그인이 필요하다고 보고 로그인 카드를 요청했는가
 * @param savedSiteLogin 이 사이트 자체 로그인에 쓸 저장값이 있는가
 * @param pressedProvider 누른 간편 로그인 단추. 열린 화면이 그 서비스의 것으로 확인되기 전까지만 있다
 * @param pageErrorAsked 화면이 사이트의 오류 페이지인지도 묻는가. 비서의 로그인 알림에서만 켠다
 * @param chosenWay 사용자가 골라 서버가 그 자리를 연 앱 방법(코드나 QR). 없으면 null 이다
 * @param pressAsked 비서가 로그인 화면에서 눌러도 되는 단추도 묻는가. 비서의 화면 조작을 막을지 정하는 판단에서만 켠다
 */
public record LoginJudgeAsk(Long userId, Long originExecutionId, boolean child, JudgeQuestion question, String site, String providerSite, LoginStep previous,
    boolean submitted, String remembered, List<String> held, Map<String, Object> blocked, Integer rememberedAccount, boolean providerReturned,
    boolean loginRequested, boolean savedSiteLogin, LoginMethod.Option pressedProvider, boolean pageErrorAsked, WayKind chosenWay, boolean pressAsked) {

    public LoginJudgeAsk {
        held = held == null ? List.of() : held.stream().filter(value -> value != null && !value.isEmpty()).toList();
        blocked = blocked == null ? null : Map.copyOf(blocked);
    }


    /** 앞 고르기가 막힌 까닭이 없는 물음이다. */
    public LoginJudgeAsk(Long userId, Long originExecutionId, boolean child, JudgeQuestion question, String site, String providerSite, LoginStep previous,
        boolean submitted, String remembered, List<String> held) {
        this(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, null, null, false, false, false, null, false, null, false);
    }


    /** 복귀 판단 맥락을 더한 물음이다. */
    public LoginJudgeAsk(Long userId, Long originExecutionId, boolean child, JudgeQuestion question, String site, String providerSite, LoginStep previous,
        boolean submitted, String remembered, List<String> held, Map<String, Object> blocked, boolean providerReturned) {
        this(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked, null, providerReturned, false, false, null, false, null, false);
    }


    /** 앞 고르기가 막힌 까닭을 더한 물음이다. */
    public LoginJudgeAsk withBlocked(Map<String, Object> reason) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, reason,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressedProvider, pageErrorAsked, chosenWay, pressAsked);
    }


    /** 가릴 값을 바꾼 물음이다. */
    public LoginJudgeAsk withHeld(List<String> values) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, values, blocked,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressedProvider, pageErrorAsked, chosenWay, pressAsked);
    }


    /** 전에 고른 계정의 요소 번호를 더한 물음이다. */
    public LoginJudgeAsk withRememberedAccount(Integer n) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked, n,
            providerReturned, loginRequested, savedSiteLogin, pressedProvider, pageErrorAsked, chosenWay, pressAsked);
    }


    /** 비서가 이 일에 로그인이 필요하다고 판단해 카드를 요청한 물음이다. */
    public LoginJudgeAsk withLoginRequested() {
        return withLoginRequested(true);
    }


    /** 비서가 이 일에 로그인을 요청했는지 맥락을 바꾼다. */
    public LoginJudgeAsk withLoginRequested(boolean requested) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, requested, savedSiteLogin, pressedProvider, pageErrorAsked, chosenWay, pressAsked);
    }


    /** 자체 로그인 저장값은 보내지 않고 쓸 수 있는지만 알린다. */
    public LoginJudgeAsk withSavedSiteLogin(boolean available) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, loginRequested, available, pressedProvider, pageErrorAsked, chosenWay, pressAsked);
    }


    /** 화면이 사이트의 오류 페이지인지도 묻는다. 카드와 다시 로그인의 판단에는 켜지 않는다. 오류 페이지의 로그인 링크를 눌러 이어 가는 길을 막기 때문이다. */
    public LoginJudgeAsk withPageErrorAsked() {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressedProvider, true, chosenWay, pressAsked);
    }


    /** 간편 로그인 계정 단계가 끝난 뒤 원래 사이트로 돌아왔다는 맥락을 더한다. */
    public LoginJudgeAsk withProviderReturned(boolean returned) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, returned, loginRequested, savedSiteLogin, pressedProvider, pageErrorAsked, chosenWay, pressAsked);
    }


    /** 방금 누른 간편 로그인 단추를 더한다. */
    public LoginJudgeAsk withPressedProvider(LoginMethod.Option pressed) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressed, pageErrorAsked, chosenWay, pressAsked);
    }


    @Override
    public String toString() {
        return "LoginJudgeAsk[userId=" + userId + ", originExecutionId=" + originExecutionId + ", question=" + question + ", site=" + site + "]";
    }


    /** 사용자가 골라 그 자리를 연 앱 방법을 더한다. */
    public LoginJudgeAsk withChosenWay(WayKind way) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressedProvider, pageErrorAsked, way, pressAsked);
    }


    /** 비서가 눌러도 되는 단추도 묻게 한다. */
    public LoginJudgeAsk withPressAsked() {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressedProvider, pageErrorAsked, chosenWay, true);
    }


    /** 앱에 넣을 코드와 QR 을 묻는가. 카드는 사이트의 로그인 화면에서 값을 내기 전에만 보인다. 간편 로그인을 따라가는 중이거나 값을 낸 뒤, 비서가 누를 것만 묻는 때면 묻지 않는다. */
    public boolean phoneAsked() {
        return providerSite == null && pressedProvider == null && !providerReturned && !submitted && !pressAsked;
    }


    /** 고를 로그인 방법의 목록을 묻는가. 사용자가 이미 골라 그 자리를 열었으면 묻지 않는다. */
    public boolean waysAsked() {
        return phoneAsked() && chosenWay == null;
    }
}
