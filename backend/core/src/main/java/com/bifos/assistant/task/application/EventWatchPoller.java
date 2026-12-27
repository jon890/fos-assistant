package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.modelchoice.application.SharedQuotaGate;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.connector.connection.application.ConnectorEventWatches;
import com.bifos.assistant.connector.connection.domain.EventWatchState;
import com.bifos.assistant.connector.connection.domain.EventWatchTarget;
import com.bifos.assistant.connector.connection.domain.type.EventWatchResult;
import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.hermes.application.dto.ConnectorEventListing;
import com.bifos.assistant.hermes.domain.ConnectorEventWatch;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesEventFeedClient;
import com.bifos.assistant.proactive.check.application.CheckAnnouncements;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.config.EventWatchProperties;
import com.bifos.assistant.task.config.TaskProperties;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사건 감지를 켠 바인딩마다 모델 없이 새 항목을 확인하고, 있을 때만 사건 실행을 연다(ADR-20261105 / event-watch).
 *
 * <p>순서와 까닭은 {@code docs/features/proactive/proactive/flow.md} 의 「사건 감지」 가 갖는다. 확인은 가상 스레드 하나가 바인딩을 차례로 본다. 일정
 * 스레드를 붙잡지 않기 위해서다. 한 바인딩의 실패는 그 바인딩만 건너뛴다. 기동 정리({@link TaskRunRecovery})가 끝나기 전에는 돌지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EventWatchPoller {

    private static final Duration DAY = Duration.ofHours(24);

    /** 지점을 둔 채 쌓을 수 있는 이미 본 식별자 수다. 대시보드가 받는 상한보다 작다. */
    static final int MAX_SEEN = 500;

    /** 새 항목 없이 시간 때문에 연달아 이만큼 끊기면 남은 항목을 건너뛰고 지점을 옮긴다. */
    static final int MAX_SLOW_READS = 3;
    /** 연속 실패로 세는 연결 문제다. 동시 호출 한도나 Hermes 장애의 {@code unavailable} 은 다시 연결할 일이 아니라 세지 않는다. */
    private static final Set<ConnectorCallError> CONNECTION_PROBLEMS = Set.of(ConnectorCallError.CREDENTIAL_REJECTED, ConnectorCallError.FORBIDDEN);

    private final ServiceTimeProperties serviceTime;
    private final ConnectorEventWatches watches;
    private final EventWatchNotices notices;
    private final HermesEventFeedClient feed;
    private final HermesConnectorClient installs;
    private final ProactiveCheckService proactiveChecks;
    private final ProactiveCheckRepository checks;
    private final CheckAnnouncements announcements;
    private final TaskRunRepository runs;
    private final AgentService agents;
    private final AppUserRepository users;
    private final SignInRevocation revocation;
    private final EventWatchProperties properties;
    private final TaskProperties taskProperties;
    private final TaskRunRecovery recovery;
    private final TransactionTemplate transactions;
    private final BackgroundTasks backgroundTasks;
    private final Clock clock;
    private final DeployIntake intake;

    private final AtomicBoolean running = new AtomicBoolean();


    @Scheduled(cron = "${assistant.event-watch.check-cron}")
    public void runScheduled() {
        if (!recovery.finished() || !running.compareAndSet(false, true)) {
            return;
        }
        try {
            backgroundTasks.start("event-watch", () -> {
                try {
                    checkAll();
                } finally {
                    running.set(false);
                }
            });
        } catch (RuntimeException ex) {
            running.set(false);
            log.warn("사건 감지 확인을 시작하지 못했다", ex);
        }
    }


    /**
     * 켜진 바인딩을 번호 순으로 하나씩 확인한다.
     *
     * <p>배포 중이면 Hermes 의 사건 목록을 읽기 전에 멈춘다. 읽은 위치를 옮기지 않아 풀린 뒤 다음 돌기가 같은 사건을 다시 읽는다(무중단 배포 스펙
     * REQ2). 입장권은 살펴보기의 turn 잠금을 잡을 때까지 쥔다.
     */
    public void checkAll() {
        for (EventWatchTarget target : watches.targets()) {
            Optional<Admission> admitted = intake.admitAuto();
            if (admitted.isEmpty()) {
                log.info("배포 중이라 사건 감지 확인을 풀린 뒤로 미룬다");
                return;
            }
            try (Admission admission = admitted.get()) {
                check(target);
            } catch (RuntimeException ex) {
                log.warn("사건 감지 확인이 실패했다 bindingId={}", target.bindingId(), ex);
            }
        }
    }


    /** 바인딩 하나를 확인한다. 조회는 잠금 밖에서 하고 결과를 쓸 때 다시 잠근다. */
    void check(EventWatchTarget target) {
        EventWatchState state = EventWatchState.fromJson(target.state());
        if (state == null) {
            return;
        }
        Instant now = clock.instant();
        Optional<ConnectorManifest> manifest = declaration(target, state);
        Optional<CurrentUser> owner = owner(target, state);
        if (manifest.isEmpty() || owner.isEmpty() || !target.usable() || !ConnectorEventWatches.toolAllowed(manifest.get())) {
            update(target.bindingId(), current -> current.checked(now, EventWatchResult.BLOCKED, 0));
            return;
        }
        LocalDate today = now.atZone(serviceTime.zone()).toLocalDate();
        if (state.runsOn(today) >= properties.maxRunsPerDay() || userDailyLimitReached(owner.get(), now)
            || announcements.limitReached(owner.get().id())) {
            update(target.bindingId(), current -> current.checked(now, EventWatchResult.DAILY_LIMIT, 0));
            return;
        }
        Instant since = state.since(properties.overlap());
        Instant queriedAt = clock.instant();
        ConnectorEventListing listing = feed.listEvents(target.connectorId(), target.profile(), since,
            state.seen().stream().map(EventWatchState.Seen::id).toList());
        if (listing == null || !listing.ok()) {
            boolean connectionProblem = listing != null && CONNECTION_PROBLEMS.contains(listing.error());
            String title = manifest.get().title();
            transactions.executeWithoutResult(status -> {
                watches.update(target.bindingId(), current -> current.failed(now, connectionProblem));
                if (connectionProblem) {
                    notices.failed(target.bindingId(), target.userId(), title, properties.failureThreshold(), now);
                }
            });
            return;
        }
        Set<String> seenIds = state.seen().stream().map(EventWatchState.Seen::id).collect(Collectors.toSet());
        List<String> fresh = listing.items().stream()
            .map(ConnectorEventListing.Item::id)
            .filter(id -> !seenIds.contains(id))
            .distinct()
            .toList();
        if (fresh.isEmpty() && listing.timedOut() && state.slowReads() + 1 < MAX_SLOW_READS) {
            // 한 번 늦은 것으로 밀린 항목을 버리지 않는다. 지점을 두고 다음 확인에서 다시 읽는다.
            update(target.bindingId(), current -> current.readSlowly(now));
            return;
        }
        List<String> loaded = fresh.stream().limit(properties.maxItemsPerRun()).toList();
        Instant checkpoint = nextCheckpoint(target, state, listing, fresh, loaded, queriedAt);
        List<EventWatchState.Seen> nowSeen = new ArrayList<>(state.seen().stream()
            .filter(seen -> !seen.at().isBefore(checkpoint.minus(properties.overlap())))
            .toList());
        loaded.forEach(id -> nowSeen.add(new EventWatchState.Seen(id, queriedAt)));
        if (fresh.isEmpty()) {
            update(target.bindingId(), current -> current.reachable()
                .checked(now, EventWatchResult.NO_NEW, 0)
                .consumed(checkpoint, nowSeen, false, today));
            return;
        }
        if (!toolGuardInstalled(target)) {
            // 판정 plugin 이 없거나 옛 버전이면 위험한 도구를 막을 수 없어 깨우지 않는다. 지점을 두고 다음 확인에서 다시 본다.
            update(target.bindingId(), current -> current.reachable().checked(now, EventWatchResult.BLOCKED, fresh.size()));
            return;
        }
        wake(target, state, manifest.get(), owner.get(), loaded, fresh.size(), nowSeen, checkpoint, today, now);
    }


    /**
     * 이번 조회를 쓴 뒤의 확인 지점이다. 싣지 못한 항목이 남았거나, 쪽 상한이나 시간 때문에 받지 못한 항목이 있으면 지점을 두어 다음 확인이 이어서 받는다. 같은 자리를 맴돌지 않게
     * 지점을 옮기는 때는 셋이다. 이미 본 식별자가 상한을 넘거나, 새 항목 없이 쪽 상한에 닿거나, 새 항목 없이 시간 때문에 {@link #MAX_SLOW_READS} 번
     * 연달아 끊긴 때다.
     */
    private Instant nextCheckpoint(EventWatchTarget target, EventWatchState state, ConnectorEventListing listing, List<String> fresh,
        List<String> loaded, Instant queriedAt) {
        if (fresh.size() == loaded.size() && !listing.truncated()) {
            return queriedAt;
        }
        if (!fresh.isEmpty() && state.seen().size() + loaded.size() <= MAX_SEEN) {
            return state.checkpoint();
        }
        log.warn("사건 감지의 밀린 항목을 다 읽지 못해 남은 항목을 건너뛴다 bindingId={} seen={} timedOut={}", target.bindingId(),
            state.seen().size(), listing.timedOut());
        return queriedAt;
    }


    /**
     * 그 profile 에 사건 실행의 도구 판정을 하는 {@code fos-ctx} 가 깔려 있고, 그 에이전트의 어느 바인딩도 gateway 재시작을 기다리지 않는가
     * (ADR-20261105 / event-watch). 바인딩의 {@code READY} 는 마지막 연결 확인 때의 값이라 깨울 때마다 설치 상태를 다시 읽는다. 읽지
     * 못하면 깨우지 않는다.
     */
    private boolean toolGuardInstalled(EventWatchTarget target) {
        try {
            return !watches.restartPending(target.agentId())
                && installs.readConnector(target.profile(), target.connectorId()).guardsEventRuns();
        } catch (RuntimeException ex) {
            log.warn("사건 감지의 설치 상태를 읽지 못해 깨우지 않았다 bindingId={}", target.bindingId(), ex);
            return false;
        }
    }


    /** 새 항목으로 사건 실행을 연다. 지점은 살펴보기 줄과 같은 트랜잭션에서 옮긴다. 바쁘거나 막히면 옮기지 않는다. */
    private void wake(EventWatchTarget target, EventWatchState state, ConnectorManifest manifest, CurrentUser owner, List<String> loaded,
        int freshCount, List<EventWatchState.Seen> nowSeen, Instant checkpoint, LocalDate today, Instant now) {
        ConnectorEventWatch watch = manifest.eventWatch();
        EventBatch batch = new EventBatch(target.bindingId(), manifest.id(), manifest.title(), watch.noun(), watch.link(), loaded.size(),
            loaded);
        try {
            proactiveChecks.startEvent(owner, target.agentCode(), batch,
                check -> {
                    // 조회 중 감지를 껐거나 바인딩을 뗐으면 살펴보기 저장도 취소해 모델을 부르지 않는다.
                    if (watches.update(target.bindingId(), current -> current.reachable()
                        .checked(now, EventWatchResult.WOKE, freshCount)
                        .consumed(checkpoint, nowSeen, true, today)).isEmpty()) {
                        throw new ApiException(ErrorCode.EVENT_WATCH_DISABLED, "event watch is no longer enabled");
                    }
                });
        } catch (ApiException ex) {
            boolean busy = ex.code() == ErrorCode.USER_BUSY || ex.code() == ErrorCode.CONVERSATION_BUSY;
            boolean exhausted = SharedQuotaGate.stopped(ex);
            // 확인 도중 감지를 끈 것과 하루 한도를 다 쓴 것은 실패가 아니다.
            if (!busy && !exhausted && ex.code() != ErrorCode.EVENT_WATCH_DISABLED) {
                warnFirstBlock(target, state, "wake", ex.code());
            }
            EventWatchResult result = busy ? EventWatchResult.BUSY : exhausted ? EventWatchResult.SHARED_QUOTA_EXHAUSTED : EventWatchResult.BLOCKED;
            update(target.bindingId(), current -> current.reachable().checked(now, result, freshCount));
        }
    }


    /**
     * 사용자의 하루 발화 상한에 닿았는가. 예약 작업의 발화와 모델을 부른 사건 실행을 함께 센다. 모델 없이 끝난 확인은 세지 않는다.
     */
    private boolean userDailyLimitReached(CurrentUser owner, Instant now) {
        long fired = runs.countRecentExcludingKind(owner.id(), now.minus(DAY), TaskRunStatus.SKIPPED, TaskKind.BRIEFING);
        long woke = checks.countByUserIdAndTriggerAndStartedAtAfter(owner.id(), CheckTrigger.EVENT, now.minus(DAY));
        return fired + woke >= taskProperties.maxRunsPerDay();
    }


    /** 사건 감지 선언이다. 카탈로그를 읽지 못하면 이번 확인을 막힌 것으로 둔다. */
    private Optional<ConnectorManifest> declaration(EventWatchTarget target, EventWatchState state) {
        try {
            return watches.declaring(target.connectorId());
        } catch (ApiException ex) {
            warnFirstBlock(target, state, "declaration", ex.code());
            return Optional.empty();
        }
    }


    /** 주인이 아직 허용 목록에 있고 그 에이전트로 대화를 시작할 수 있으면 그 사용자다. */
    private Optional<CurrentUser> owner(EventWatchTarget target, EventWatchState state) {
        Optional<AppUser> found = users.findById(target.userId());
        if (found.isEmpty() || revocation.revoked(found.get().email())) {
            return Optional.empty();
        }
        AppUser user = found.get();
        CurrentUser owner = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        try {
            agents.requireStartable(owner, target.agentCode());
        } catch (ApiException ex) {
            warnFirstBlock(target, state, "owner", ex.code());
            return Optional.empty();
        }
        return Optional.of(owner);
    }


    /**
     * 예외로 막힌 확인을 남긴다. 확인은 몇 분마다 돌아 같은 까닭이 이어지므로 직전 결과가 막힘이 아닐 때 한 번만 남긴다. 예외 메시지는 남기지
     * 않는다.
     */
    private static void warnFirstBlock(EventWatchTarget target, EventWatchState state, String stage, ErrorCode code) {
        if (state.lastResult() != EventWatchResult.BLOCKED) {
            log.warn("사건 감지가 막혔다 bindingId={} stage={} code={}", target.bindingId(), stage, code);
        }
    }


    private void update(Long bindingId, UnaryOperator<EventWatchState> change) {
        transactions.executeWithoutResult(status -> watches.update(bindingId, change));
    }
}
