package com.bifos.assistant.testsupport;

import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.ModelAskRuns;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 서비스를 직접 만드는 테스트가 모델에게 한 번 묻는 실행을 만든다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestModelAskRuns {

    public static ModelAskRuns of(AgentRuntimes runtimes, UserExecutionLimiter limiter, ExecutionRecorder recorder) {
        return new ModelAskRuns(runtimes, limiter,
            new StaticListableBeanFactory(Map.of("recorder", recorder)).getBeanProvider(ExecutionRecorder.class), new TrackingBackgroundTasks());
    }
}
