package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 살펴보기에서도 브라우저를 켜고 읽을 수 있다. 권한 밖 기억을 읽는 실행은 격리한다.
 */
@Component
@RequiredArgsConstructor
public class BrowserStartPolicy {

    private final ProactiveCheckGuard checks;


    public boolean canStart(AgentExecution execution) {
        return !checks.restrictedMemoryTree(execution);
    }


    /** 읽기 경계의 실행에서는 화면에 입력하거나 제출할 수 없다. */
    public boolean writeBlocked(AgentExecution execution) {
        return checks.checkOf(execution)
            .map(check -> check.trigger() == CheckTrigger.EVENT || !check.directWritesAllowed())
            .orElse(false);
    }
}
