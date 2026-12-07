package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.List;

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
 * @param remembered 제공자 등록 도메인 없이 기억한 간편 로그인 단추의 글. 판단이 같은 제공자 단추를 찾게 맥락으로 준다. 없으면 null 이다
 * @param held 진행 기록이 쥔 값. 요약에서 가린다
 */
public record LoginJudgeAsk(Long userId, Long originExecutionId, boolean child, JudgeQuestion question, String site, String providerSite, LoginStep previous,
    boolean submitted, String remembered, List<String> held) {

    public LoginJudgeAsk {
        held = held == null ? List.of() : held.stream().filter(value -> value != null && !value.isEmpty()).toList();
    }


    @Override
    public String toString() {
        return "LoginJudgeAsk[userId=" + userId + ", originExecutionId=" + originExecutionId + ", question=" + question + ", site=" + site + "]";
    }
}
