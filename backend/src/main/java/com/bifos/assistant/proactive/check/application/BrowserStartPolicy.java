package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 먼저 살펴보기와 매일 깨우기의 루트와 자식은 꺼진 브라우저를 켜지 않는다. */
@Component
@RequiredArgsConstructor
public class BrowserStartPolicy {

    private final ProactiveCheckGuard checks;


    public boolean canStart(AgentExecution execution) {
        return !checks.isCheckTree(execution);
    }
}
