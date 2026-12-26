package com.bifos.assistant.chat.modelask.application;

import com.bifos.assistant.chat.modelask.domain.type.ModelAskKind;
import com.bifos.assistant.chat.modelask.domain.type.UnfinishedRun;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 모델에게 한 번 묻는 실행을 보내고 기다린다. 결과를 받지 못하면 남은 원격 실행을 정리한다. 이런 실행은 대화가 없어 대화 멈추기로 멈추지 않으므로 여기서
 * 정리하지 않으면 Hermes 에 남는다. 실행 줄은 끝내지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ModelAskSubmission {

    private final AgentRuntimes runtimes;
    private final UserExecutionLimiter limiter;
    /** 실행 기록은 로그인 판단과 답 중 글 판단을 거쳐 이 빈으로 돌아오는 순환이 있어 부를 때 꺼낸다. */
    private final ObjectProvider<ExecutionRecorder> recorders;
    private final BackgroundTasks backgroundTasks;


    /**
     * 보내고 끝날 때까지 기다려 결과를 돌려준다. 실패로 끝난 실행도 결과로 돌려준다. 결과를 받지 못하면 {@link ModelAskKind#unfinished()} 대로 원격
     * 실행을 정리하고 그 예외를 그대로 던진다.
     *
     * @param answerLimit 자리의 한도보다 먼저 그만둘 때까지의 시간. 넘으면 {@link AnswerTimedOut} 이다. 두지 않으면 null 이다
     * @param onSubmitted run 번호를 받은 직후, 실행 줄에 적기 전에 부른다
     */
    RunResult run(AgentExecution execution, RunCommand command, ModelAskKind kind, Duration answerLimit, Consumer<String> onSubmitted) {
        RuntimeTarget target = command.target();
        String runId = runtimes.of(target).submit(command);
        try {
            onSubmitted.accept(runId);
            recorders.getObject().attachRunId(execution, runId);
            return within(execution, answerLimit, () -> runtimes.of(target).awaitCompletion(command, runId, kind.runWait()));
        } catch (RuntimeException ex) {
            if (runId != null) {
                settle(execution, target, runId, kind.unfinished());
            }
            throw ex;
        }
    }


    private RunResult within(AgentExecution execution, Duration limit, Supplier<RunResult> waiting) {
        if (limit == null) {
            return waiting.get();
        }
        CompletableFuture<RunResult> answer = new CompletableFuture<>();
        backgroundTasks.start("model-ask-wait-" + execution.id(), () -> {
            try {
                answer.complete(waiting.get());
            } catch (RuntimeException ex) {
                answer.completeExceptionally(ex);
            }
        });
        try {
            return answer.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            throw new AnswerTimedOut(ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for the model answer", ex);
        } catch (ExecutionException ex) {
            throw ex.getCause() instanceof RuntimeException runtime ? runtime : new IllegalStateException(ex.getCause());
        }
    }


    private void settle(AgentExecution execution, RuntimeTarget target, String runId, UnfinishedRun unfinished) {
        if (unfinished == UnfinishedRun.HOLD_SLOT) {
            limiter.holdUntilRemoteEnds(execution.userId(), execution.id(), target, runId, false);
        } else {
            stopQuietly(target, runId);
        }
    }


    /** 보낸 실행에 멈추라고 보낸다. 보내지 못하면 로그만 남긴다. */
    void stopQuietly(RuntimeTarget target, String runId) {
        try {
            runtimes.of(target).stop(target, runId);
        } catch (RuntimeException ex) {
            log.warn("모델에게 한 번 묻는 실행을 멈추지 못했다 runId={} kind={}", runId, ex.getClass().getSimpleName());
        }
    }
}
