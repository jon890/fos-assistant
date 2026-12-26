package com.bifos.assistant.chat.modelask.application;

import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.chat.modelask.application.dto.ModelAnswer;
import com.bifos.assistant.chat.modelask.application.dto.ModelAsk;
import com.bifos.assistant.chat.modelask.application.dto.ModelQuestion;
import com.bifos.assistant.chat.modelask.domain.type.UnfinishedRun;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.chat.modelask.domain.ModelAskCancelled;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 대화 turn 이나 위임이 아니라 모델에게 한 번 묻고 끝나는 실행을 보내고 결과를 기다린다. 화면 판단, 요약, 추천 질문, 뜻 판정이 쓴다.
 *
 * <p>보낸 실행의 번호를 실행 줄에 적고, 결과를 받지 못하면 남은 원격 실행을 정리하는 일까지 맡는다. 이런 실행은 대화가 없어 대화 멈추기로
 * 멈추지 않으므로 여기서 정리하지 않으면 Hermes 에 남는다. 실행 줄은 부르는 쪽이 만든다. 입력과 답은 로그에 넣지 않는다. 트랜잭션 밖에서 부른다.
 *
 * <p>짧은 판단은 {@link #ask} 를 부른다. 시간 제한, 답 읽기, 실패 구분, 실행 줄 끝내기까지 한 번에 한다. 결과를 받은 뒤의 일이 다른 요약, 추천 질문, 뜻
 * 판정은 {@link #run(ModelAsk)} 으로 결과만 받고 실행 줄을 스스로 끝낸다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ModelAskRuns {

    /** {@link ModelQuestion#answerLimit()} 안에 답이 오지 않은 실행의 오류 코드다. */
    public static final String TIMED_OUT = "TIMEOUT";

    private final AgentRuntimes runtimes;
    private final UserExecutionLimiter limiter;
    /** 실행 기록은 로그인 판단과 답 중 글 판단을 거쳐 이 빈으로 돌아오는 순환이 있어 부를 때 꺼낸다. */
    private final ObjectProvider<ExecutionRecorder> recorders;
    private final BackgroundTasks backgroundTasks;


    /**
     * 한 번 묻고 답을 읽어 실행 줄까지 끝낸다. 던지지 않고 실패를 {@link ModelAnswer#failureCode()} 로 돌려준다.
     *
     * <p>답 글은 실행 줄에 적지 않고 사용량과 모델만 남긴다. 실행이 성공하면 답을 읽지 못해도 실행 줄은 성공이다. 읽은 값이 쓸 만한지는 {@code reader} 가
     * 정한다.
     *
     * @param prepare 보낼 실행을 만든다. 보내기 직전의 확인도 여기서 한다. 던지면 보내지 않고 실행 줄을 실패로 남긴다
     * @param onSubmitted run 번호를 받은 직후, 실행 줄에 적기 전에 부른다
     * @param reader 답 글을 값으로 바꾼다. 답 글은 null 일 수 있다
     */
    public <T> ModelAnswer<T> ask(ModelQuestion question, Supplier<RunCommand> prepare, Consumer<String> onSubmitted, Function<String, T> reader) {
        AgentExecution execution = question.execution();
        RunResult result = null;
        String code;
        boolean rejected = false;
        try {
            ModelAsk ask = new ModelAsk(execution, prepare.get(), question.runWait(), question.unfinished());
            result = run(ask, onSubmitted, waiting -> within(question, waiting));
            if (!result.succeeded()) {
                code = question.failedRunCode() == null ? failureCode(result) : question.failedRunCode();
                recorders.getObject().fail(execution, question.agent(), result, question.choice(), code);
                return new ModelAnswer<>(null, result, code);
            }
            recorders.getObject().complete(execution, question.agent(), result, question.choice());
            return new ModelAnswer<>(reader.apply(result.output()), result, null);
        } catch (ModelAskCancelled ex) {
            code = ex.code();
        } catch (AnswerTimedOut ex) {
            code = TIMED_OUT;
        } catch (RuntimeException ex) {
            code = ex instanceof ApiException api ? api.code().name() : question.errorCode();
            rejected = ex instanceof HermesRequestRejected;
            log.info("모델에게 한 번 묻는 실행이 실패했다 executionId={} code={} kind={}", execution.id(), code, ex.getClass().getSimpleName());
        }
        failQuietly(execution, code);
        return new ModelAnswer<>(null, result, code, rejected);
    }


    /** 결과를 {@link ModelQuestion#answerLimit()} 까지만 기다린다. 넘으면 {@link AnswerTimedOut} 이다. 두지 않았으면 런타임 쪽 한도만 따른다. */
    private RunResult within(ModelQuestion question, Supplier<RunResult> waiting) {
        Duration limit = question.answerLimit();
        if (limit == null) {
            return waiting.get();
        }
        CompletableFuture<RunResult> answer = new CompletableFuture<>();
        backgroundTasks.start("model-ask-wait-" + question.execution().id(), () -> {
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


    /** 정한 시간 안에 답이 오지 않았다. */
    private static final class AnswerTimedOut extends RuntimeException {

        private AnswerTimedOut(Throwable cause) {
            super(cause);
        }
    }


    /** 보내고 끝날 때까지 기다린다. 자세한 약속은 {@link #run(ModelAsk, Consumer, Function)} 과 같다. */
    public RunResult run(ModelAsk ask) {
        return run(ask, runId -> {
        }, Supplier::get);
    }


    /**
     * 보내고 끝날 때까지 기다려 결과를 돌려준다. 실패로 끝난 실행도 결과로 돌려준다.
     *
     * <p>결과를 받지 못하면 {@link ModelAsk#unfinished()} 대로 원격 실행을 정리하고 그 예외를 그대로 던진다. 실행 줄은 끝내지 않는다. 부르는 쪽이
     * {@link #failQuietly} 로 끝낸다.
     *
     * @param onSubmitted run 번호를 받은 직후, 실행 줄에 적기 전에 부른다
     * @param awaiting 결과를 기다리는 일을 받아 부른다. 더 짧은 상한을 두려면 여기서 감싼다. 던지면 결과를 받지 못한 것으로 본다
     */
    RunResult run(ModelAsk ask, Consumer<String> onSubmitted, Function<Supplier<RunResult>, RunResult> awaiting) {
        RunCommand command = ask.command();
        String runId = runtimes.of(command.target()).submit(command);
        try {
            onSubmitted.accept(runId);
            recorders.getObject().attachRunId(ask.execution(), runId);
            return awaiting.apply(() -> runtimes.of(command.target()).awaitCompletion(command, runId, ask.runWait()));
        } catch (RuntimeException ex) {
            settleUnfinished(ask, runId);
            throw ex;
        }
    }


    private void settleUnfinished(ModelAsk ask, String runId) {
        if (runId == null) {
            return;
        }
        RuntimeTarget target = ask.command().target();
        if (ask.unfinished() == UnfinishedRun.HOLD_SLOT) {
            limiter.holdUntilRemoteEnds(ask.execution().userId(), ask.execution().id(), target, runId, false);
        } else {
            stopQuietly(target, runId);
        }
    }


    /** 보낸 실행에 멈추라고 보낸다. 보내지 못하면 로그만 남긴다. */
    public void stopQuietly(RuntimeTarget target, String runId) {
        try {
            runtimes.of(target).stop(target, runId);
        } catch (RuntimeException ex) {
            log.warn("모델에게 한 번 묻는 실행을 멈추지 못했다 runId={} kind={}", runId, ex.getClass().getSimpleName());
        }
    }


    /** 결과 없이 끝난 실행 줄을 실패로 남긴다. 남기지 못하면 로그만 남긴다. */
    public void failQuietly(AgentExecution execution, String code) {
        try {
            recorders.getObject().fail(execution, code);
        } catch (RuntimeException ex) {
            log.warn("모델에게 한 번 묻는 실행 줄을 실패로 남기지 못했다 executionId={} kind={}", execution.id(), ex.getClass().getSimpleName());
        }
    }


    /** 실패로 끝난 결과를 실행 줄에 적을 오류 코드다. 런타임이 적은 종료 상태를 대문자로 쓰고 없으면 {@code UNKNOWN} 이다. */
    public static String failureCode(RunResult result) {
        return result.statusLabel() == null ? "UNKNOWN" : result.statusLabel().toUpperCase();
    }
}
