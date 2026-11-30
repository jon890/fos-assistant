package com.bifos.assistant.acp.infra;

import com.bifos.assistant.acp.config.AcpProperties;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunLookup;
import com.bifos.assistant.runtime.application.dto.RunResult;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.application.port.AgentRuntime;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import jakarta.annotation.PreDestroy;
import java.io.Closeable;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.json.JsonMapper;

/**
 * 실행 port 의 Agent Client Protocol(ACP) 구현이다. 런타임 종류마다 이 클래스를 상속한 빈이 하나 있다.
 *
 * <p>대상의 {@code unit} 마다 런타임 프로세스 하나를 띄워 표준 입출력으로 붙들고, 세션 번호로 turn 을 나눈다. {@code location} 은
 * 쓰지 않는다. 실행 번호는 여기서 만들고 메모리에만 둔다. Control Plane 이 다시 뜨면 도는 실행을 잃고 조회는 {@code NOT_FOUND}
 * 다. 계약과 런타임별 실측은 docs/features/runtime-abstraction/design.md 의 「ACP 구현」 이 갖는다.
 */
@Slf4j
public abstract class AcpAgentRuntime implements AgentRuntime {

    /** 끝난 실행을 조회와 사건 읽기에 답하려고 기억해 두는 수다. */
    private static final int REMEMBERED_RUNS = 256;

    private final RuntimeKind kind;
    private final AcpProperties properties;
    private final AcpLauncher launcher;
    private final BackgroundTasks tasks;
    private final JsonMapper mapper;
    private final Map<String, AcpUnit> units = new ConcurrentHashMap<>();
    private final Map<String, AcpRun> runs = new LinkedHashMap<>();
    private final ReentrantLock starting = new ReentrantLock();
    private final AcpUsageLedger ledger;


    /**
     * @param ledger prompt 의 답에 사용량을 넣지 않는 런타임의 사용량 기록. 없는 런타임이면 null 이고, 답에도 없으면 토큰을 주지
     * 않는 것으로 적는다
     */
    AcpAgentRuntime(
        RuntimeKind kind, AcpProperties properties, AcpLauncher launcher, BackgroundTasks tasks, JsonMapper mapper,
        AcpUsageLedger ledger) {
        this.kind = kind;
        this.properties = properties;
        this.launcher = launcher;
        this.tasks = tasks;
        this.mapper = mapper;
        this.ledger = ledger;
    }


    @Override
    public RuntimeKind kind() {
        return kind;
    }


    /**
     * 세션을 열고 prompt 를 보낸다. 사진을 받지 못하는 런타임에 사진이 든 실행을 보내면 런타임에 보내지 않고 실패로 끝난 실행을 준다.
     *
     * <p>프로세스를 띄우지 못했거나 세션을 열지 못하면 {@code HERMES_RUN_FAILED} 를 던진다. 다음 제출이 프로세스를 다시 띄운다.
     */
    @Override
    public String submit(RunCommand command) {
        AcpProperties.Launch launch = properties.runtimes().get(kind);
        String unitName = command.target().unit();
        String runId = "acp-" + UUID.randomUUID();
        SessionRuntime runtime = launch == null ? null : new SessionRuntime(launch.model(), launch.provider());
        try {
            AcpRun run;
            try {
                run = send(command, launch, runId, runtime);
            } catch (AcpException ex) {
                AcpUnit dead = units.get(unitName);
                if (ex.getCode() != null || dead != null && dead.connection.alive()) {
                    throw ex;
                }
                // 지난 turn 뒤에 죽은 프로세스였다. 다시 띄워 한 번 더 보낸다
                run = send(command, launch, runId, runtime);
            }
            remember(run);
            return runId;
        } catch (RuntimeException ex) {
            // 메시지는 남기지 않는다. ACP 오류의 메시지는 런타임이 쓴 글이라 비밀값이 섞일 수 있다. 잇는 원인도 메시지를 뺀 사본이다
            log.warn("ACP 런타임에 실행을 보내지 못했다 kind={} unit={} cause={}", kind, unitName, AcpFailures.summary(ex));
            throw new ApiException(ErrorCode.HERMES_RUN_FAILED, "could not submit the run to the runtime", AcpRedactedFailure.of(ex));
        }
    }


    private AcpRun send(RunCommand command, AcpProperties.Launch launch, String runId, SessionRuntime runtime) {
        String unitName = command.target().unit();
        AcpUnit unit = unitOf(launch, unitName);
        if (!command.images().isEmpty() && !unit.acceptsImages()) {
            AcpRun refused = new AcpRun(runId, null, false, runtime, null);
            refused.fail(RunResult.IMAGE_UNSUPPORTED, "the runtime does not accept image input");
            return refused;
        }
        String sent = command.sessionId();
        AcpSession session = unit.session(
            sent != null && sent.startsWith(RunCommand.RUNTIME_SESSION_PREFIX) ? sent.substring(RunCommand.RUNTIME_SESSION_PREFIX.length()) : null, unitName);
        long mark = ledger == null ? 0 : ledger.mark(unitName);
        AcpRun run = new AcpRun(
            runId, RunCommand.RUNTIME_SESSION_PREFIX + session.id(), session.lost(), runtime,
            ledger == null ? null : () -> ledger.read(unitName, mark, session.id()));
        unit.prompt(run, session.id(), command);
        return run;
    }


    /** 제출한 때부터 센 한도를 넘기면 런타임에 멈추라고 보내고 그 실행을 실패로 끝낸 뒤 {@code HERMES_RUN_TIMEOUT} 을 던진다. */
    @Override
    public RunResult awaitCompletion(RunCommand command, String runId, RunWait wait) {
        AcpRun run = find(runId);
        if (run == null) {
            throw new ApiException(ErrorCode.HERMES_RUN_FAILED, "the runtime does not know this run");
        }
        Duration limit = wait == RunWait.BACKGROUND ? properties.backgroundRunTimeout() : properties.runTimeout();
        try {
            long left = limit.toNanos() - (System.nanoTime() - run.startedAt);
            return run.result.get(Math.max(1, left), TimeUnit.NANOSECONDS);
        } catch (TimeoutException ex) {
            run.abandon("the run did not finish within the limit");
            throw new ApiException(ErrorCode.HERMES_RUN_TIMEOUT, "the runtime run did not finish in time");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.HERMES_RUN_FAILED, "stopped waiting for the runtime run", ex);
        } catch (ExecutionException ex) {
            // 지금 AcpRun 은 결과를 정상 완료로만 끝낸다. 실패를 예외로 끝내게 바뀌어도 원인이 남도록 둔 방어 길이다
            log.warn("ACP 실행의 결과를 받지 못했다 kind={} runId={} cause={}", kind, runId, AcpFailures.summary(ex.getCause()));
            throw new ApiException(ErrorCode.HERMES_RUN_FAILED, "stopped waiting for the runtime run", AcpRedactedFailure.of(ex.getCause()));
        }
    }


    @Override
    public void openEvents(
        RuntimeTarget target, String runId, Consumer<RunEvent> onEvent, Consumer<Closeable> onOpened,
        ToolDetailScope scope) {
        AcpRun run = find(runId);
        if (run == null) {
            return;
        }
        AtomicBoolean closed = new AtomicBoolean();
        onOpened.accept(() -> {
            closed.set(true);
            run.wake();
        });
        // Hermes 사건 스트림의 읽기 한도와 같게, 사건이 사람이 기다리는 한도만큼 없으면 읽기를 끝낸다
        run.read(onEvent, scope, closed::get, properties.runTimeout(), properties.backgroundRunTimeout());
    }


    @Override
    public void stop(RuntimeTarget target, String runId) {
        AcpRun run = find(runId);
        if (run != null) {
            run.abandon(null);
        }
    }


    /** ACP 에는 세션을 지우는 표준이 없다. 세션은 런타임 디렉터리에 남고 지우는 일은 운영 절차가 맡는다. */
    @Override
    public void deleteSession(RuntimeTarget target, String sessionId) {
    }


    @Override
    public RunLookup lookupRun(RuntimeTarget target, String runId) {
        AcpRun run = find(runId);
        if (run == null) {
            return RunLookup.notFound();
        }
        return run.finished() ? RunLookup.finished(run.result.join()) : RunLookup.running();
    }


    @PreDestroy
    void shutdown() {
        List.copyOf(units.values()).forEach(unit -> unit.connection.close());
    }


    /**
     * 그 단위의 살아 있는 프로세스다. 없으면 띄운다. 띄우기는 한 번에 하나만 한다. 띄우다 실패하면 연결이 닫히며 이 표를 건드리므로
     * 표의 갱신 함수 안에서 띄우지 않는다.
     */
    private AcpUnit unitOf(AcpProperties.Launch launch, String unitName) {
        starting.lock();
        try {
            AcpUnit running = units.get(unitName);
            if (running == null || !running.connection.alive()) {
                running = start(launch, unitName);
                units.put(unitName, running);
            }
            return running;
        } finally {
            starting.unlock();
        }
    }


    private AcpUnit start(AcpProperties.Launch launch, String unitName) {
        AcpTransport transport = launcher.launch(launch, unitName);
        AcpUnit[] holder = new AcpUnit[1];
        AcpUnit unit = new AcpUnit(
            launch, transport, properties.handshakeTimeout(), mapper, () -> units.remove(unitName, holder[0]));
        holder[0] = unit;
        tasks.start("acp-" + kind.name().toLowerCase() + "-" + unitName, unit.connection::readLoop);
        try {
            unit.initialize();
        } catch (RuntimeException ex) {
            // 오류로 답한 런타임은 프로세스가 살아 있다. 표에 넣지 않을 연결이라 여기서 닫는다
            unit.connection.close();
            throw ex;
        }
        return unit;
    }


    private AcpRun find(String runId) {
        synchronized (runs) {
            return runs.get(runId);
        }
    }


    /** 새 실행을 기억하고, 수를 넘으면 오래된 끝난 실행부터 잊는다. 도는 실행은 잊지 않는다. */
    private void remember(AcpRun run) {
        synchronized (runs) {
            runs.put(run.runId, run);
            Iterator<AcpRun> oldest = runs.values().iterator();
            while (runs.size() > REMEMBERED_RUNS && oldest.hasNext()) {
                if (oldest.next().finished()) {
                    oldest.remove();
                }
            }
        }
    }
}
