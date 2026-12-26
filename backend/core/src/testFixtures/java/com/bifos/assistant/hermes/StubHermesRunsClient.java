package com.bifos.assistant.hermes;

import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.runtime.domain.TokenUsage;
import java.util.Set;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunLookup;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.runtime.application.dto.SteerOutcome;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.SubagentSessionUsage;
import com.bifos.assistant.shared.error.ApiException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 실제 Hermes Runtime 없이 Control Plane 을 검사하는 대역이다.
 *
 * <p>여러 스레드가 함께 부른다. 흐름이 Researcher 와 Engineer 를 나란히 띄우므로, 받은 명령과 제출한
 * 실행을 동시에 쓸 수 있는 자료 구조에 담는다.
 */
public class StubHermesRunsClient implements HermesRunsClient {

    /** 붙잡은 제출이 풀리지 않아도 이어지는 시간이다. */
    private static final Duration SUBMIT_HOLD_LIMIT = Duration.ofSeconds(10);

    private final List<HermesRunCommand> received = new CopyOnWriteArrayList<>();
    private volatile HermesRunResult nextResult;
    private final Deque<HermesRunResult> queuedResults = new ArrayDeque<>();
    private final Map<String, HermesRunResult> submittedResults = new ConcurrentHashMap<>();
    /** run 번호마다 마지막으로 기다린 한도의 종류다. */
    private final Map<String, RunWait> waits = new ConcurrentHashMap<>();
    private volatile Function<HermesRunCommand, HermesRunResult> answer;
    private volatile ApiException nextFailure;
    private volatile Runnable beforeAwait = () -> {
    };
    private final List<String> stopped = new CopyOnWriteArrayList<>();
    /** 중지와 조회가 받은 profile 이다. run 번호로 찾는다. 저장된 profile 로 가는지 볼 때 쓴다. */
    private final Map<String, String> stoppedProfiles = new ConcurrentHashMap<>();
    private final Map<String, String> lookupProfiles = new ConcurrentHashMap<>();
    private final Map<String, String> sessionRuntimeProfiles = new ConcurrentHashMap<>();
    /** {@link #releaseIfLost} 로 받은 run 번호. 잃은 실행 미리 풀기가 무엇을 넘겼는지 본다. */
    private final List<String> released = new CopyOnWriteArrayList<>();
    private RuntimeException releaseFailure;
    private volatile Consumer<String> onStop = runId -> {
    };

    /** 비어 있지 않으면 제출이 이것이 열릴 때까지 멈춘다. */
    private volatile CountDownLatch submitGate;

    /** 세션 조회가 답할 값이다. 비어 있으면 읽지 못한 것으로 본다. */
    private volatile SessionRuntime sessionRuntime;
    private volatile Runnable onSessionRuntime = () -> {
    };

    private final List<SessionLookup> sessionLookups = new CopyOnWriteArrayList<>();

    private final List<SessionLookup> subagentUsageLookups = new CopyOnWriteArrayList<>();

    /** 자식 session 조회가 session 번호마다 답할 값이다. 없으면 읽지 못한 것으로 본다. */
    private final Map<String, SubagentSessionUsage> subagentUsages = new ConcurrentHashMap<>();

    private final Map<String, Deque<HermesRunLookup>> lookupAnswers = new ConcurrentHashMap<>();
    private final Map<String, LookupFailure> lookupFailures = new ConcurrentHashMap<>();
    private final List<String> lookups = new CopyOnWriteArrayList<>();

    /** 지우라고 받은 session 을 받은 순서대로 담는다. {@code failSessionDeletes} 를 걸면 받지 않고 그 예외를 던진다. */
    private final List<SessionLookup> deletedSessions = new CopyOnWriteArrayList<>();

    private volatile RuntimeException sessionDeleteFailure;

    /** 끼우기에 차례로 돌려줄 결과다. 비면 받음으로 답한다. */
    private final Deque<SteerOutcome> steerOutcomes = new ArrayDeque<>();

    /** 끼우라고 받은 run 번호와 글을 받은 순서대로 담는다. */
    private final List<SteerRequest> steered = new CopyOnWriteArrayList<>();

    private volatile Runnable beforeSteer = () -> {
    };

    /** 답 중 글 판단 session 이 받은 실행이다. 대화 turn 의 실행 수를 세는 검사가 흔들리지 않게 따로 둔다. */
    private final List<HermesRunCommand> judged = new CopyOnWriteArrayList<>();
    private final Set<String> judgeRuns = ConcurrentHashMap.newKeySet();
    private final AtomicInteger judgeRunSeq = new AtomicInteger();
    private volatile Function<HermesRunCommand, String> judgeAnswer = command -> STEER_VERDICT;
    private volatile Runnable beforeJudgeAwait = () -> {
    };

    /** 답 중 글 판단의 기본 답이다. 방향 바꾸기라 그 글을 도는 답에 넣는다(이전 steer 와 같은 동작). */
    public static final String STEER_VERDICT = "{\"intent\":\"steer\",\"ambiguous\":false,\"stop\":null,\"followUp\":false}";


    /** 답 중 글 판단 실행이 낼 답이다. null 이면 실패로 끝난다. */
    public void willJudge(Function<HermesRunCommand, String> answer) {
        judgeAnswer = answer;
    }


    public void willJudge(String output) {
        judgeAnswer = command -> output;
    }


    /** 판정 profile 실행의 결과를 기다리기 전에 부른다. 판단이 늦는 경우를 만든다. */
    public void beforeJudgeAwait(Runnable action) {
        beforeJudgeAwait = action;
    }


    public List<HermesRunCommand> judged() {
        return List.copyOf(judged);
    }


    public void willReturn(HermesRunResult result) {
        this.nextResult = result;
        this.nextFailure = null;
    }


    /** 대화 실행과 후속 실행처럼 순서가 있는 결과를 차례로 돌려준다. */
    public void willReturnInOrder(HermesRunResult... results) {
        synchronized (queuedResults) {
            queuedResults.clear();
            Collections.addAll(queuedResults, results);
        }
        nextFailure = null;
    }


    /**
     * 받은 지시를 보고 결과를 정한다.
     *
     * <p>나란히 도는 실행은 순서가 정해지지 않아 {@link #willReturnInOrder} 로는 무엇이 무엇의 답인지
     * 고정할 수 없다. 지시로 고르면 순서와 무관하게 같은 답이 돌아온다.
     */
    public void willAnswer(Function<HermesRunCommand, HermesRunResult> answer) {
        this.answer = answer;
        this.nextFailure = null;
    }


    /** 세션 조회가 실제로 돈 provider 와 모델을 이렇게 답하게 한다. */
    public void willReportSessionRuntime(SessionRuntime runtime) {
        this.sessionRuntime = runtime;
    }


    /** 세션 조회를 받을 때마다 부른 스레드에서 돌린다. */
    public void onSessionRuntime(Runnable action) {
        this.onSessionRuntime = action;
    }


    /** 그 자식 session 을 물으면 이 사용량을 답하게 한다. */
    public void willReportSubagentUsage(String sessionId, SubagentSessionUsage usage) {
        subagentUsages.put(sessionId, usage);
    }


    /** 세션 조회가 받은 주소와 profile, session 번호. 부른 순서다. */
    public List<SessionLookup> sessionLookups() {
        return sessionLookups;
    }


    /** 자식 session 조회가 받은 주소와 profile, session 번호. 부른 순서다. */
    public List<SessionLookup> subagentUsageLookups() {
        return subagentUsageLookups;
    }


    /**
     * 그 run 을 물을 때 차례로 돌려줄 답이다. 마지막 답은 되풀이한다.
     * 같은 run 에 다시 부르면 앞에 정한 답을 버리고 새 답으로 바꾼다.
     */
    public void willLookup(String runId, HermesRunLookup... answers) {
        Deque<HermesRunLookup> queue = new ArrayDeque<>();
        Collections.addAll(queue, answers);
        // 마지막 응답도 큐 안에 남겨, 조회가 교체 전후 어느 큐를 잡아도 등록된 run 을 잃지 않게 한다.
        lookupAnswers.put(runId, queue);
    }


    /** 처음 {@code times} 번은 예외를 던지고 그 뒤에는 {@link #willLookup} 의 답을 준다. 다시 부르면 남은 횟수를 바꾼다. */
    public void willFailLookup(String runId, ApiException failure, int times) {
        lookupFailures.put(runId, new LookupFailure(failure, new AtomicInteger(times)));
    }


    /** 물은 run 번호를 순서대로. */
    public List<String> lookups() {
        return lookups;
    }


    public void willFail(ApiException failure) {
        this.nextFailure = failure;
        this.nextResult = null;
    }


    public List<HermesRunCommand> received() {
        return received;
    }


    /** 완료를 기다리기 직전에 실행해 제출 뒤 저장된 상태를 검사한다. */
    public void beforeAwait(Runnable action) {
        this.beforeAwait = action;
    }


    /**
     * 이 뒤의 제출을 {@link #releaseSubmits()} 까지 붙잡는다. 제출을 기다리는 쪽의 제한 시간을 검사할 때 쓴다.
     *
     * <p>받은 명령은 붙잡기 전에 남긴다. 풀지 않아도 {@link #SUBMIT_HOLD_LIMIT} 가 지나면 제출이 이어져 스레드가 검사보다
     * 오래 살지 않는다.
     */
    public void holdSubmits() {
        submitGate = new CountDownLatch(1);
    }


    /** 붙잡은 제출을 모두 놓는다. */
    public void releaseSubmits() {
        CountDownLatch gate = submitGate;
        submitGate = null;
        if (gate != null) {
            gate.countDown();
        }
    }


    /** 끼우기에 이 결과들을 차례로 돌려준다. 다 쓰면 받음으로 답한다. */
    public void willSteer(SteerOutcome... outcomes) {
        synchronized (steerOutcomes) {
            steerOutcomes.clear();
            steerOutcomes.addAll(List.of(outcomes));
        }
    }


    /** 끼우기 요청을 받은 뒤 답하기 전에 돌린다. 응답을 기다리는 동안 turn 이 끝나는 경쟁을 흉내 낸다. */
    public void beforeSteer(Runnable action) {
        this.beforeSteer = action;
    }


    public List<SteerRequest> steered() {
        return steered;
    }


    public void onStop(Consumer<String> action) {
        this.onStop = action;
    }


    public List<String> stopped() {
        return stopped;
    }


    /** 그 run 의 중지가 받은 profile 이다. 중지를 받지 않았으면 null 이다. */
    public String stoppedProfile(String runId) {
        return stoppedProfiles.get(runId);
    }


    /** 그 session 의 실제 모델 조회가 받은 profile 이다. 조회를 받지 않았으면 null 이다. */
    public String sessionRuntimeProfile(String sessionId) {
        return sessionRuntimeProfiles.get(sessionId);
    }


    /** 그 run 의 마지막 조회가 받은 profile 이다. 조회를 받지 않았으면 null 이다. */
    public String lookupProfile(String runId) {
        return lookupProfiles.get(runId);
    }


    public void reset() {
        received.clear();
        nextResult = null;
        synchronized (queuedResults) {
            queuedResults.clear();
        }
        submittedResults.clear();
        waits.clear();
        answer = null;
        nextFailure = null;
        beforeAwait = () -> {
        };
        sessionRuntime = null;
        onSessionRuntime = () -> {
        };
        sessionLookups.clear();
        subagentUsageLookups.clear();
        subagentUsages.clear();
        deletedSessions.clear();
        sessionDeleteFailure = null;
        stopped.clear();
        stoppedProfiles.clear();
        lookupProfiles.clear();
        sessionRuntimeProfiles.clear();
        released.clear();
        releaseFailure = null;
        onStop = runId -> {
        };
        lookupAnswers.clear();
        lookupFailures.clear();
        lookups.clear();
        synchronized (steerOutcomes) {
            steerOutcomes.clear();
        }
        steered.clear();
        beforeSteer = () -> {
        };
        judged.clear();
        judgeRuns.clear();
        judgeAnswer = command -> STEER_VERDICT;
        beforeJudgeAwait = () -> {
        };
        releaseSubmits();
    }


    @Override
    public String submit(HermesRunCommand command) {
        if (command.sessionId() != null && (command.sessionId().startsWith("mid-turn-judge-")
            || RunSession.withoutTools(command.sessionId()))) {
            judged.add(command);
            String runId = "judge-run-" + judgeRunSeq.incrementAndGet();
            judgeRuns.add(runId);
            String output = judgeAnswer.apply(command);
            submittedResults.put(runId, HermesRunResult.of(runId, command.sessionId(), output == null ? "failed" : "completed", output,
                command.model() == null ? "model" : command.model(),
                command.provider() == null ? "provider" : command.provider(), TokenUsage.empty()));
            return runId;
        }
        received.add(command);
        awaitGate();
        if (nextFailure != null) {
            throw nextFailure;
        }
        HermesRunResult result = resultFor(command);
        String runId = result == null ? "run-stub" : result.runId();
        if (result != null) {
            submittedResults.put(runId, result);
        }
        return runId;
    }


    @Override
    public HermesRunResult awaitCompletion(HermesRunCommand command, String runId, RunWait wait) {
        if (runId != null) {
            waits.put(runId, wait);
        }
        if (runId != null && judgeRuns.contains(runId)) {
            beforeJudgeAwait.run();
            return submittedResults.get(runId);
        }
        beforeAwait.run();
        if (nextFailure != null) {
            throw nextFailure;
        }
        return submittedResults.getOrDefault(runId, nextResult);
    }


    /** 그 run 을 마지막으로 기다린 한도의 종류다. 기다린 적이 없으면 null 이다. */
    public RunWait waitOf(String runId) {
        return waits.get(runId);
    }


    @Override
    public void stop(String apiBaseUrl, String profileName, String runId) {
        if (runId != null && profileName != null) {
            stoppedProfiles.put(runId, profileName);
        }
        stopped.add(runId);
        onStop.accept(runId);
    }


    @Override
    public SteerOutcome steer(String apiBaseUrl, String profileName, String runId, String text) {
        steered.add(new SteerRequest(runId, text));
        beforeSteer.run();
        synchronized (steerOutcomes) {
            SteerOutcome next = steerOutcomes.pollFirst();
            return next == null ? SteerOutcome.ACCEPTED : next;
        }
    }


    @Override
    public HermesRunLookup lookupRun(String apiBaseUrl, String profileName, String runId) {
        if (runId != null && profileName != null) {
            lookupProfiles.put(runId, profileName);
        }
        lookups.add(runId);
        LookupFailure failure = lookupFailures.get(runId);
        if (failure != null && failure.remaining().getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw failure.failure();
        }
        Deque<HermesRunLookup> queue = lookupAnswers.get(runId);
        if (queue == null) {
            return HermesRunLookup.notFound();
        }
        synchronized (queue) {
            if (queue.size() > 1) {
                return queue.pollFirst();
            }
            HermesRunLookup last = queue.peekFirst();
            return last == null ? HermesRunLookup.notFound() : last;
        }
    }


    @Override
    public void releaseIfLost(String apiBaseUrl, String profileName, String runId) {
        released.add(runId);
        if (releaseFailure != null) {
            throw releaseFailure;
        }
    }


    /** {@link #releaseIfLost} 로 받은 run 번호를 받은 순서대로 준다. */
    public List<String> releasedRuns() {
        return List.copyOf(released);
    }


    /** 다음 {@link #releaseIfLost} 부터 이 예외를 던진다. Hermes 에 닿지 못하는 것을 흉내 낸다. */
    public void failReleases(RuntimeException failure) {
        this.releaseFailure = failure;
    }


    @Override
    public SessionRuntime readSessionRuntime(String apiBaseUrl, String profileName, String sessionId) {
        if (sessionId != null && profileName != null) {
            sessionRuntimeProfiles.put(sessionId, profileName);
        }
        sessionLookups.add(new SessionLookup(apiBaseUrl, profileName, sessionId));
        onSessionRuntime.run();
        return sessionRuntime;
    }


    @Override
    public void deleteSession(String apiBaseUrl, String profileName, String sessionId) {
        RuntimeException failure = sessionDeleteFailure;
        if (failure != null) {
            throw failure;
        }
        deletedSessions.add(new SessionLookup(apiBaseUrl, profileName, sessionId));
    }


    public List<SessionLookup> deletedSessions() {
        return List.copyOf(deletedSessions);
    }


    /** 다음 session 삭제부터 그 예외를 던진다. null 을 주면 다시 받는다. */
    public void failSessionDeletes(RuntimeException failure) {
        this.sessionDeleteFailure = failure;
    }


    @Override
    public SubagentSessionUsage readSubagentUsage(String apiBaseUrl, String profileName, String sessionId) {
        subagentUsageLookups.add(new SessionLookup(apiBaseUrl, profileName, sessionId));
        return subagentUsages.get(sessionId);
    }


    private void awaitGate() {
        CountDownLatch gate = submitGate;
        if (gate == null) {
            return;
        }
        try {
            gate.await(SUBMIT_HOLD_LIMIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }


    private HermesRunResult resultFor(HermesRunCommand command) {
        if (answer != null) {
            return answer.apply(command);
        }
        synchronized (queuedResults) {
            if (!queuedResults.isEmpty()) {
                return queuedResults.removeFirst();
            }
        }
        return nextResult;
    }


    /** 예외와 그 예외를 던질 남은 횟수를 함께 교체한다. */
    private record LookupFailure(ApiException failure, AtomicInteger remaining) {
    }

    /** session 을 물은 한 번이다. 어느 Hermes 의 어느 profile 에 물었는지 함께 담는다. */
    public record SteerRequest(String runId, String text) {
    }

    public record SessionLookup(String apiBaseUrl, String profileName, String sessionId) {
    }
}
