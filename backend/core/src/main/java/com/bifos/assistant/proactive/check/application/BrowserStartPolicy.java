package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 먼저 살펴보기와 매일 깨우기의 루트와 자식은 꺼진 브라우저를 켜지 않는다. 웹 서비스를 읽는 브리핑 루트의 열기만 예외이고, 그 예외는 범위를 아는 브라우저 도구 입구
 * ({@code BrowserToolAccess.start})가 건다(briefing-personalization 설계 「브라우저 켜기와 자리 기다림」).
 */
@Component
@RequiredArgsConstructor
public class BrowserStartPolicy {

    private final ProactiveCheckGuard checks;


    public boolean canStart(AgentExecution execution) {
        return !checks.isCheckTree(execution);
    }


    /** 읽기 경계의 실행에서는 화면에 입력하거나 제출할 수 없다. */
    public boolean writeBlocked(AgentExecution execution) {
        return checks.checkOf(execution)
            .map(check -> check.trigger() == CheckTrigger.EVENT || !check.directWritesAllowed())
            .orElse(false);
    }
}
