package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.JudgeUse;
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
 * @param use 답을 어디에 쓰는가. 묻는 범위를 정한다
 * @param chosenWay 사용자가 골라 서버가 그 자리를 연 앱 방법(코드나 QR). 없으면 null 이다
 * @param onPhone 카드가 앱에 옮길 코드나 QR 을 보인 뒤인가. 모델에는 알리지 않고, 끝났다는 답을 방법의 답 없이 믿을지 정한다
 */
public record LoginJudgeAsk(Long userId, Long originExecutionId, boolean child, JudgeQuestion question, String site, String providerSite, LoginStep previous,
    boolean submitted, String remembered, List<String> held, Map<String, Object> blocked, Integer rememberedAccount, boolean providerReturned,
    boolean loginRequested, boolean savedSiteLogin, LoginMethod.Option pressedProvider, JudgeUse use, WayKind chosenWay, boolean onPhone) {

    public LoginJudgeAsk {
        held = held == null ? List.of() : held.stream().filter(value -> value != null && !value.isEmpty()).toList();
        blocked = blocked == null ? null : Map.copyOf(blocked);
    }


    /** 앞 고르기가 막힌 까닭이 없는 물음이다. */
    public LoginJudgeAsk(Long userId, Long originExecutionId, boolean child, JudgeQuestion question, String site, String providerSite, LoginStep previous,
        boolean submitted, String remembered, List<String> held) {
        this(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, null, null, false, false, false, null, JudgeUse.CARD, null, false);
    }


    /** 복귀 판단 맥락을 더한 물음이다. */
    public LoginJudgeAsk(Long userId, Long originExecutionId, boolean child, JudgeQuestion question, String site, String providerSite, LoginStep previous,
        boolean submitted, String remembered, List<String> held, Map<String, Object> blocked, boolean providerReturned) {
        this(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked, null, providerReturned, false, false, null, JudgeUse.CARD, null, false);
    }


    /** 앞 고르기가 막힌 까닭을 더한 물음이다. */
    public LoginJudgeAsk withBlocked(Map<String, Object> reason) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, reason,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressedProvider, use, chosenWay, onPhone);
    }


    /** 가릴 값을 바꾼 물음이다. */
    public LoginJudgeAsk withHeld(List<String> values) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, values, blocked,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressedProvider, use, chosenWay, onPhone);
    }


    /** 전에 고른 계정의 요소 번호를 더한 물음이다. */
    public LoginJudgeAsk withRememberedAccount(Integer n) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked, n,
            providerReturned, loginRequested, savedSiteLogin, pressedProvider, use, chosenWay, onPhone);
    }


    /** 비서가 이 일에 로그인이 필요하다고 판단해 카드를 요청한 물음이다. */
    public LoginJudgeAsk withLoginRequested() {
        return withLoginRequested(true);
    }


    /** 비서가 이 일에 로그인을 요청했는지 맥락을 바꾼다. */
    public LoginJudgeAsk withLoginRequested(boolean requested) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, requested, savedSiteLogin, pressedProvider, use, chosenWay, onPhone);
    }


    /** 자체 로그인 저장값은 보내지 않고 쓸 수 있는지만 알린다. */
    public LoginJudgeAsk withSavedSiteLogin(boolean available) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, loginRequested, available, pressedProvider, use, chosenWay, onPhone);
    }


    /** 답을 어디에 쓰는지 정한 물음이다. */
    public LoginJudgeAsk withUse(JudgeUse where) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressedProvider, where, chosenWay, onPhone);
    }


    /** 간편 로그인 계정 단계가 끝난 뒤 원래 사이트로 돌아왔다는 맥락을 더한다. */
    public LoginJudgeAsk withProviderReturned(boolean returned) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, returned, loginRequested, savedSiteLogin, pressedProvider, use, chosenWay, onPhone);
    }


    /** 방금 누른 간편 로그인 단추를 더한다. */
    public LoginJudgeAsk withPressedProvider(LoginMethod.Option pressed) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressed, use, chosenWay, onPhone);
    }


    @Override
    public String toString() {
        return "LoginJudgeAsk[userId=" + userId + ", originExecutionId=" + originExecutionId + ", question=" + question + ", site=" + site + "]";
    }


    /** 사용자가 골라 그 자리를 연 앱 방법을 더한다. */
    public LoginJudgeAsk withChosenWay(WayKind way) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressedProvider, use, way, onPhone);
    }


    /** 카드가 앱에 옮길 코드나 QR 을 보인 뒤인지 바꾼다. */
    public LoginJudgeAsk withOnPhone(boolean shown) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressedProvider, use, chosenWay, shown);
    }


    /** 화면이 사이트의 오류 페이지인지도 묻는가. */
    public boolean pageErrorAsked() {
        return use == JudgeUse.LOGIN_REQUEST;
    }


    /** 로그인 방법과 앱에 넣을 코드, QR 을 묻는가. 카드는 사이트의 로그인 화면에서 값을 내기 전에만 보인다. 간편 로그인을 따라가는 중이거나 값을 낸 뒤면 묻지 않는다. */
    public boolean waysAsked() {
        return use == JudgeUse.CARD && providerSite == null && pressedProvider == null && !providerReturned && !submitted;
    }


    /** 화면만 보고 답하는 첫 물음인가. 저장값, 기억한 간편 로그인, 막힌 까닭, 고른 방법을 함께 알린 물음의 답은 다른 물음이 나눠 쓰지 못한다. */
    public boolean screenOnly() {
        return question == JudgeQuestion.FIRST && providerSite == null && pressedProvider == null && !providerReturned && !submitted && blocked == null
            && remembered == null && rememberedAccount == null && !savedSiteLogin && chosenWay == null;
    }
}
