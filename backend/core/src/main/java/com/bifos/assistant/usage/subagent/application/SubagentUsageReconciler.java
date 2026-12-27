package com.bifos.assistant.usage.subagent.application;

import com.bifos.assistant.usage.subagent.domain.type.SubagentUnconfirmedReason;
import com.bifos.assistant.usage.subagent.domain.type.SubagentUsageStatus;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.runtime.domain.RuntimeTarget;
import com.bifos.assistant.usage.pricing.application.CostEstimator;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.runtime.application.AgentRuntimes;
import com.bifos.assistant.hermes.infra.client.ProfileModelDefaultsClient;
import com.bifos.assistant.hermes.infra.client.SubagentProviderClient;
import com.bifos.assistant.hermes.application.dto.ProfileModelDefaults;
import com.bifos.assistant.hermes.application.dto.SubagentProviderLookup;
import com.bifos.assistant.runtime.domain.SubagentSessionUsage;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.pricing.domain.ExecutionCost;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.subagent.domain.SubagentUsageJob;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.subagent.infra.repository.SubagentUsageJobRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 대화 응답과 분리해 최종 자식 사용량과 profile 기본 강도를 보완한다.
 *
 * <p>재조회 작업 줄은 native 자식 한 명의 사용량 원장이다. 종료를 확인한 자식의 provider, 모델, 토큰,
 * 환산 금액을 그 줄에 한 번만 적고, 합계는 그 줄의 값을 더한다. 완료 사건은 표시용으로만 남긴다.
 * 근거는 ADR-062 에 있다.
 *
 * <p>session 응답에 provider 가 없으면 대시보드 plugin 의 읽기 경로에서 자식의 provider 를 읽어 환산한다(ADR-067).
 */
@Service
@Slf4j
public class SubagentUsageReconciler {

    /** 끝난 부모 실행의 자식 시작 사건을 작업 줄로 옮기는 기간이다. 이보다 오래된 시작 사건은 작업 줄이 생기지 않는다. */
    static final Duration DISCOVERY_WINDOW = Duration.ofHours(24);

    private static final int EVENT_MODEL_LIMIT = 128;

    /** 자식이 끝난 뒤 이 시간 동안만 닿지 않는 대시보드를 기다린다. 지나면 provider 없이 적는다. */
    private static final Duration PROVIDER_RETRY_WINDOW = Duration.ofMinutes(10);

    private final AgentExecutionRepository executions;
    private final ExecutionEventRepository events;
    private final SubagentUsageJobRepository jobs;
    private final AgentService agents;
    private final AgentRuntimes runtimes;
    private final ProfileModelDefaultsClient defaults;
    private final SubagentProviderClient providers;
    private final CostEstimator estimator;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final BackgroundTasks backgroundTasks;
    private final Semaphore slots = new Semaphore(4);
    private final Set<String> active = ConcurrentHashMap.newKeySet();


    @Autowired
    public SubagentUsageReconciler(
        AgentExecutionRepository executions,
        ExecutionEventRepository events,
        SubagentUsageJobRepository jobs,
        AgentService agents,
        AgentRuntimes runtimes,
        ProfileModelDefaultsClient defaults,
        SubagentProviderClient providers,
        CostEstimator estimator,
        PlatformTransactionManager manager,
        BackgroundTasks backgroundTasks) {
        this(
            executions,
            events,
            jobs,
            agents,
            runtimes,
            defaults,
            providers,
            estimator,
            manager,
            Clock.systemUTC(),
            backgroundTasks);
    }


    SubagentUsageReconciler(
        AgentExecutionRepository executions,
        ExecutionEventRepository events,
        SubagentUsageJobRepository jobs,
        AgentService agents,
        AgentRuntimes runtimes,
        ProfileModelDefaultsClient defaults,
        SubagentProviderClient providers,
        CostEstimator estimator,
        PlatformTransactionManager manager,
        Clock clock,
        BackgroundTasks backgroundTasks) {
        this.executions = executions;
        this.events = events;
        this.jobs = jobs;
        this.agents = agents;
        this.runtimes = runtimes;
        this.defaults = defaults;
        this.providers = providers;
        this.estimator = estimator;
        this.transaction = new TransactionTemplate(manager);
        this.clock = clock;
        this.backgroundTasks = backgroundTasks;
    }


    @Scheduled(cron = "${assistant.usage.reconcile-cron:*/5 * * * * *}")
    public void reconcile() {
        Instant now = clock.instant();
        Instant tick = now.truncatedTo(ChronoUnit.MICROS);
        discover(now);
        List<AgentExecution> unknownDefaults = executions.findUnknownReasoningDefaults(now.minus(Duration.ofHours(24)), PageRequest.of(0, 20));
        if (!unknownDefaults.isEmpty()) {
            launch("profile:defaults", () -> supplementDefaults(unknownDefaults));
        }
        for (SubagentUsageJob job : jobs.findTop20ByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(SubagentUsageStatus.WAITING, tick)) {
            launch("child:" + job.id(), () -> poll(job.id(), tick));
        }
    }


    /** 종료 직후 재기동된 경우에도 시작 사건을 다시 훑어 누락 작업을 만든다. */
    void discover(Instant now) {
        for (ExecutionEvent start : events.findUnscheduledChildren(now.minus(DISCOVERY_WINDOW), PageRequest.of(0, 20))) {
            transaction.executeWithoutResult(status -> {
                AgentExecution parent = executions.lockById(start.executionId()).orElse(null);
                if (parent == null || parent.finishedAt() == null) {
                    return;
                }
                if (jobs.existsByProfileNameAndChildSessionId(parent.profileName(), start.hermesSessionId())) {
                    return;
                }
                Agent agent = agents.findById(parent.agentId()).orElse(null);
                SubagentUsageJob job = SubagentUsageJob.create(parent, start, agent == null ? "" : agent.apiBaseUrl(), now);
                if (agent == null || agent.isDeleted()) {
                    job.expire(SubagentUnconfirmedReason.AGENT_MISSING);
                } else if (!parent.profileName().equals(agent.hermesProfile())) {
                    job.expire(SubagentUnconfirmedReason.PROFILE_CHANGED);
                }
                // 처리할 수 없는 시작 사건도 소비해 뒤의 정상 작업 발견을 막지 않는다.
                jobs.save(job);
            });
        }
    }


    private void launch(String key, Runnable action) {
        if (!active.add(key)) {
            return;
        }
        if (!slots.tryAcquire()) {
            active.remove(key);
            return;
        }
        backgroundTasks.start("subagent-usage-" + key, () -> {
            try {
                action.run();
            } catch (RuntimeException ex) {
                log.warn("실행 정보 보완을 마치지 못했다 작업={} kind={}", key, ex.getClass().getSimpleName());
            } finally {
                active.remove(key);
                slots.release();
            }
        });
    }


    void poll(Long jobId) {
        poll(jobId, null);
    }


    private void poll(Long jobId, Instant tick) {
        SubagentUsageJob job = jobs.findById(jobId).orElse(null);
        if (job == null || job.status() != SubagentUsageStatus.WAITING) {
            return;
        }
        Instant startedAt = clock.instant();
        SubagentSessionUsage read = job.expired(startedAt)
            ? null
            : readUsage(job);
        // 대시보드 조회도 Hermes 조회처럼 트랜잭션 밖에서 한다.
        ProviderResolution resolution = resolveProvider(job, read);
        SubagentSessionUsage usage = resolution.usage();
        Instant now = clock.instant();
        // cron 은 초 단위다. 짧은 지연은 다음 틱을 건너뛰지 않고, 느린 조회 뒤에는 완료한 초부터 기다린다.
        Instant retryBase = tick == null ? startedAt : laterSecond(tick, now);
        transaction.executeWithoutResult(status -> {
            AgentExecution parent = executions.lockById(job.executionId()).orElse(null);
            SubagentUsageJob current = jobs.findById(jobId).orElse(null);
            if (parent == null || current == null || current.status() != SubagentUsageStatus.WAITING) {
                return;
            }
            if (isFinalChild(current, usage) && resolution.waitForProvider()) {
                // 줄은 한 번만 적으므로, 대시보드가 돌아올 때까지 줄도 완료 사건도 남기지 않는다.
                if (current.expired(now)) {
                    current.expire();
                } else {
                    current.retry(now, retryBase);
                }
            } else if (isFinalChild(current, usage)) {
                // 완료 사건은 표시용이다. 부모 스트림으로 이미 왔으면 다시 만들지 않는다.
                if (!events.existsByExecutionIdAndHermesSessionIdAndEventType(
                    parent.id(), current.childSessionId(), ExecutionEventType.SUBAGENT_COMPLETED)) {
                    saveCompletion(parent, current, usage, now);
                }
                SubagentUnconfirmedReason reason = unpricedReason(usage);
                ExecutionCost cost = ExecutionCost.unknown();
                if (reason == null) {
                    cost = estimator.estimate(
                        usage.provider(),
                        usage.model(),
                        new TokenUsage(
                            usage.inclusiveInputTokens(), usage.cacheReadTokens(), usage.outputTokens(), null),
                        parent.costMode());
                    if (!cost.isKnown()) {
                        cost = ExecutionCost.unknown();
                        reason = SubagentUnconfirmedReason.PRICE_UNKNOWN;
                    }
                }
                current.record(usage, cost, reason, now);
            } else if (current.expired(now)) {
                current.expire();
            } else {
                current.retry(now, retryBase);
            }
            jobs.save(current);
        });
    }


    /** 시계가 역행해도 예약 기준을 받은 틱보다 앞당기지 않는다. 사건 시각에는 쓰지 않는다. */
    private static Instant laterSecond(Instant tick, Instant completedAt) {
        return (tick.isAfter(completedAt) ? tick : completedAt).truncatedTo(ChronoUnit.SECONDS);
    }


    /** 대시보드 조회를 반영한 자식 사용량과, 대시보드를 더 기다릴지다. */
    private record ProviderResolution(SubagentSessionUsage usage, boolean waitForProvider) {
    }


    /**
     * 그 작업 줄에 저장한 주소와 격리 단위로 하위 에이전트 사용량을 읽는다.
     *
     * <p>에이전트의 지금 값이 아니라 부모 실행이 돈 곳으로 간다. 하위 에이전트 사용량은 Hermes 실행에만 있다.
     */
    private SubagentSessionUsage readUsage(SubagentUsageJob job) {
        RuntimeTarget target = new RuntimeTarget(RuntimeKind.HERMES, job.apiBaseUrl(), job.profileName());
        return runtimes.of(target).readSubagentUsage(target, job.childSessionId());
    }


    /**
     * session 응답에 provider 가 없는 종료 자식의 provider 를 대시보드에서 읽는다.
     *
     * <p>부모 실행의 provider 로 채우지 않는다. 대시보드가 답한 모델이 session 의 모델과 다르면 다른 줄을
     * 읽은 것이라 채우지 않는다. 대시보드에 닿지 못했으면 자식이 끝난 뒤 {@link #PROVIDER_RETRY_WINDOW}
     * 동안만 기다린다.
     */
    private ProviderResolution resolveProvider(SubagentUsageJob job, SubagentSessionUsage usage) {
        if (!isFinalChild(job, usage)
            || (usage.provider() != null && !usage.provider().isBlank())) {
            return new ProviderResolution(usage, false);
        }
        SubagentProviderLookup lookup = providers.read(job.profileName(), job.childSessionId());
        if (lookup == null) {
            return new ProviderResolution(usage, false);
        }
        if (lookup.unavailable()) {
            boolean withinWindow = usage.endedAt() + PROVIDER_RETRY_WINDOW.toSeconds() > clock.instant().getEpochSecond();
            return new ProviderResolution(usage, withinWindow);
        }
        boolean hasProvider = lookup.provider() != null && !lookup.provider().isBlank();
        // 조회의 모델이 null 이면 저장소 줄에 모델이 비었다는 뜻이고 어긋남이 아니다.
        boolean sameModel = lookup.model() == null || lookup.model().equals(usage.model());
        return new ProviderResolution(hasProvider && sameModel ? usage.withProvider(lookup.provider()) : usage, false);
    }


    private void saveCompletion(AgentExecution parent, SubagentUsageJob job, SubagentSessionUsage usage, Instant now) {
        List<ExecutionEvent> starts = events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(parent.id()));
        ExecutionEvent start = starts.stream()
            .filter(event -> event.eventType() == ExecutionEventType.SUBAGENT_STARTED
                && job.childSessionId().equals(event.hermesSessionId()))
            .findFirst()
            .orElse(null);
        events.save(ExecutionEvent.builder()
            .executionId(parent.id())
            .sequence(events.lastSequence(parent.id()) + 1)
            .eventType(ExecutionEventType.SUBAGENT_COMPLETED)
            .subagentName(start == null ? null : start.subagentName())
            .hermesSessionId(job.childSessionId())
            .model(eventModel(usage.model()))
            .inputTokens(usage.inclusiveInputTokens())
            .outputTokens(usage.outputTokens())
            .durationMs(usage.durationMs())
            .failed(null)
            .detail(start == null ? null : start.detail())
            .occurredAt(now)
            .build());
    }


    /** 사건의 모델 칸 길이를 넘는 이름은 잘라 넣는다. 넘는 값은 저장이 실패해 작업 줄까지 되돌린다. */
    private static String eventModel(String model) {
        return model == null || model.length() <= EVENT_MODEL_LIMIT ? model : model.substring(0, EVENT_MODEL_LIMIT);
    }


    /** 환산을 시도하기 전에 알 수 있는 금액 미확인 까닭이다. 환산할 수 있으면 null 이다. */
    private static SubagentUnconfirmedReason unpricedReason(SubagentSessionUsage usage) {
        if (usage.provider() == null || usage.provider().isBlank()) {
            return SubagentUnconfirmedReason.PROVIDER_UNKNOWN;
        }
        if (usage.inclusiveInputTokens() == null || usage.outputTokens() == null) {
            return SubagentUnconfirmedReason.USAGE_UNKNOWN;
        }
        return null;
    }


    static boolean isFinalChild(SubagentUsageJob job, SubagentSessionUsage usage) {
        return usage != null
            && "subagent".equals(usage.source())
            && job.childSessionId().equals(usage.id())
            && usage.endedAt() != null;
    }


    /** 읽을 수 없는 최신 profile이 다음 실행의 기본 강도 보완까지 막지 않게 page 안에서 차례로 읽는다. */
    void supplementDefaults(List<AgentExecution> executions) {
        for (AgentExecution execution : executions) {
            if (supplementDefault(execution.id(), execution.profileName())) {
                return;
            }
        }
    }


    boolean supplementDefault(Long executionId, String profile) {
        ProfileModelDefaults value = defaults.read(profile);
        if (value == null) {
            return false;
        }
        return Boolean.TRUE.equals(transaction.execute(status -> {
            AgentExecution execution = executions.lockById(executionId).orElse(null);
            if (execution != null
                && execution.reasoningEffort() == null
                && execution.reasoningDefaultsCheckedAt() == null) {
                if (value.reasoningEffort() != null && !value.reasoningEffort().isBlank()) {
                    execution.recordProfileReasoningDefault(value.reasoningEffort());
                }
                execution.markReasoningDefaultsChecked(clock.instant());
                executions.save(execution);
                return true;
            }
            return false;
        }));
    }
}
