package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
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
 * @param remembered 제공자 등록 도메인 없이 기억한 간편 로그인 단추의 글
 * @param held 진행 기록이 쥔 값. 요약에서 가린다
 * @param blocked 앞 고르기로 값을 넣지 못한 까닭. 없으면 null 이다
 * @param rememberedAccount 제공자 화면에서 사용자가 전에 고른 계정과 맞는 요소 번호
 * @param providerReturned 간편 로그인 계정 단계에서 원래 사이트로 돌아왔는가
 * @param loginRequested 비서가 이 일에 로그인이 필요하다고 보고 로그인 카드를 요청했는가
 * @param savedSiteLogin 이 사이트 자체 로그인에 쓸 저장값이 있는가
 * @param pressedProvider 방금 누른 간편 로그인 단추. 제공자 화면을 아직 보지 못해 {@code providerSite} 가 비어 있을 때만 있다
 */
public record LoginJudgeAsk(Long userId, Long originExecutionId, boolean child, JudgeQuestion question, String site, String providerSite, LoginStep previous,
    boolean submitted, String remembered, List<String> held, Map<String, Object> blocked, Integer rememberedAccount, boolean providerReturned,
    boolean loginRequested, boolean savedSiteLogin, LoginMethod.Option pressedProvider) {

    public LoginJudgeAsk {
        held = held == null ? List.of() : held.stream().filter(value -> value != null && !value.isEmpty()).toList();
        blocked = blocked == null ? null : Map.copyOf(blocked);
    }


    /** 앞 고르기가 막힌 까닭이 없는 물음이다. */
    public LoginJudgeAsk(Long userId, Long originExecutionId, boolean child, JudgeQuestion question, String site, String providerSite, LoginStep previous,
        boolean submitted, String remembered, List<String> held) {
        this(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, null, null, false, false, false, null);
    }


    /** 복귀 판단 맥락을 더한 물음이다. */
    public LoginJudgeAsk(Long userId, Long originExecutionId, boolean child, JudgeQuestion question, String site, String providerSite, LoginStep previous,
        boolean submitted, String remembered, List<String> held, Map<String, Object> blocked, boolean providerReturned) {
        this(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked, null, providerReturned, false, false, null);
    }


    /** 앞 고르기가 막힌 까닭을 더한 물음이다. */
    public LoginJudgeAsk withBlocked(Map<String, Object> reason) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, reason,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressedProvider);
    }


    /** 가릴 값을 바꾼 물음이다. */
    public LoginJudgeAsk withHeld(List<String> values) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, values, blocked,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressedProvider);
    }


    /** 전에 고른 계정의 요소 번호를 더한 물음이다. */
    public LoginJudgeAsk withRememberedAccount(Integer n) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked, n,
            providerReturned, loginRequested, savedSiteLogin, pressedProvider);
    }


    /** 비서가 이 일에 로그인이 필요하다고 판단해 카드를 요청한 물음이다. */
    public LoginJudgeAsk withLoginRequested() {
        return withLoginRequested(true);
    }


    /** 비서가 이 일에 로그인을 요청했는지 맥락을 바꾼다. */
    public LoginJudgeAsk withLoginRequested(boolean requested) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, requested, savedSiteLogin, pressedProvider);
    }


    /** 자체 로그인 저장값은 보내지 않고 쓸 수 있는지만 알린다. */
    public LoginJudgeAsk withSavedSiteLogin(boolean available) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, loginRequested, available, pressedProvider);
    }


    /** 간편 로그인 계정 단계가 끝난 뒤 원래 사이트로 돌아왔다는 맥락을 더한다. */
    public LoginJudgeAsk withProviderReturned(boolean returned) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, returned, loginRequested, savedSiteLogin, pressedProvider);
    }


    /** 방금 누른 간편 로그인 단추를 더한다. */
    public LoginJudgeAsk withPressedProvider(LoginMethod.Option pressed) {
        return new LoginJudgeAsk(userId, originExecutionId, child, question, site, providerSite, previous, submitted, remembered, held, blocked,
            rememberedAccount, providerReturned, loginRequested, savedSiteLogin, pressed);
    }


    @Override
    public String toString() {
        return "LoginJudgeAsk[userId=" + userId + ", originExecutionId=" + originExecutionId + ", question=" + question + ", site=" + site + "]";
    }
}
