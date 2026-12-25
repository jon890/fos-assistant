package com.bifos.assistant.taskcatalog.application.dto;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Delegate;
import java.util.List;

/**
 * 비서 제안 실행을 열 기본 비서와 맡길 곳이다.
 *
 * @param delegates 판정 plugin 이 있고 안정 단계 플러그인 연결이 붙은 요청자의 전문 에이전트
 * @param services 기본 비서가 직접 읽을 서비스의 이름. 기본 비서에 붙어 지금 쓸 수 있는 안정 단계 플러그인만이다
 */
public record SuggestTargetPick(Agent primary, List<Delegate> delegates, List<String> services) {

    public SuggestTargetPick {
        delegates = List.copyOf(delegates);
        services = List.copyOf(services);
    }
}
