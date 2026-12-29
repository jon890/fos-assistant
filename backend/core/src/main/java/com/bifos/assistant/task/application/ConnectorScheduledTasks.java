package com.bifos.assistant.task.application;

import com.bifos.assistant.task.domain.TaskSchedule;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.orchestration.work.application.SkillDelegations;
import com.bifos.assistant.skill.library.application.service.SkillCommandCatalog;
import com.bifos.assistant.task.application.dto.ConnectorTaskRoute;
import com.bifos.assistant.task.application.dto.ConnectorTaskRoute.Kind;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.application.ConnectorBindingLookup;
import com.bifos.assistant.connector.connection.application.dto.ConnectorConnectionRef;
import com.bifos.assistant.shared.contract.connectors.ScheduledTaskStateView;
import com.bifos.assistant.shared.contract.connectors.ScheduledTaskStatusView;
import com.bifos.assistant.connector.connection.application.port.ConnectionLifecycleListener;
import com.bifos.assistant.connector.connection.application.port.ScheduledTaskStates;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorScheduledTask;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.task.config.TaskProperties;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 플러그인이 선언한 정기 작업으로 사용자의 예약 작업을 만들고, 연결을 끊으면 멈추고, 다시 연결하면 켠다(ADR-20261130 / plugin-routines).
 *
 * <p>규칙은 {@code docs/features/proactive/spending-review/design.md} 의 「연결이 만든 작업의 수명」 이 갖는다. 만들기는 사용자 행 잠금 안에서 작업 수
 * 상한을 세고, 같은 선언의 줄은 유일 색인이 하나만 남긴다. 지운 줄({@code ARCHIVED})도 남으므로 다시 만들지 않는다. 카탈로그는 트랜잭션 밖에서
 * 읽는다.
 *
 * <p>발화 때 맡을 곳도 여기서 정한다. 에이전트를 이름이 아니라 그 연결의 {@code READY} 바인딩으로 찾아, 사용자가 전문 에이전트 이름을 바꾸거나 다시
 * 만들어도 다음 발화가 돈다(설계의 「발화」).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ConnectorScheduledTasks implements ConnectionLifecycleListener, ScheduledTaskStates {

    /** 실행 시각 줄의 시각 모양이다. 작업 시간대의 ISO 8601 이다. */
    private static final DateTimeFormatter TIME = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private final ServiceTimeProperties serviceTime;
    private final TaskRepository tasks;
    private final AppUserRepository users;
    private final SignInRevocation revocation;
    private final PrimaryAgents primaryAgents;
    private final ConnectorManifests connectorManifests;
    private final ConnectorBindingLookup connections;
    private final SkillDelegations skillDelegations;
    private final SkillCommandCatalog skillCommands;
    private final TaskRunRepository runs;
    private final TransactionTemplate transactions;
    private final BackgroundTasks backgroundTasks;
    private final TaskProperties properties;
    private final Clock clock;


    /** 선언마다 줄이 없으면 만들고, 연결 해제가 멈춘 줄이면 다시 켠다. 같은 연결로 여러 번 불려도 결과가 같다. */
    @Override
    public void ready(CurrentUser user, String connectorId) {
        final List<ConnectorScheduledTask> declared;
        try {
            declared = connectorManifests.find(connectorId).map(ConnectorManifest::scheduledTasks).orElse(List.of());
        } catch (RuntimeException ex) {
            log.warn("플러그인 카탈로그를 읽지 못해 정기 작업을 만들지 않았다. 매일 돌기가 다시 만든다 connector={}", connectorId);
            return;
        }
        for (ConnectorScheduledTask task : declared) {
            ensureQuietly(user.id(), connectorId, task, true);
        }
    }


    /** 그 플러그인이 만든 켜진 줄을 멈추고 멈춘 시각을 남긴다. 이미 만든 {@code QUEUED} 발화는 시작 단계가 {@code PAUSED} 로 건너뛴다. */
    @Override
    public void disconnected(CurrentUser user, String connectorId) {
        try {
            pauseAll(user.id(), connectorId);
        } catch (RuntimeException ex) {
            log.warn("해제된 연결의 정기 작업을 멈추지 못했다. 매일 돌기가 다시 멈춘다 connector={}", connectorId, ex);
        }
    }


    /** 선언마다 그 사용자의 줄 상태다. 줄이 없고 작업 수가 상한이면 {@code LIMIT_REACHED} 다. 연결 응답을 막지 않게 읽지 못하면 비어 있다. */
    @Override
    public List<ScheduledTaskStateView> of(CurrentUser user, String connectorId) {
        final List<ConnectorScheduledTask> declared;
        try {
            declared = connectorManifests.find(connectorId).map(ConnectorManifest::scheduledTasks).orElse(List.of());
        } catch (ApiException ex) {
            return List.of();
        }
        if (declared.isEmpty()) {
            return List.of();
        }
        boolean full = tasks.countByOwnerUserIdAndKindInAndStateNot(user.id(), TaskKind.USER_KINDS, TaskState.ARCHIVED) >= properties.maxPerUser();
        List<ScheduledTaskStateView> states = new ArrayList<>();
        for (ConnectorScheduledTask task : declared) {
            Optional<Task> row = tasks.findByConnectorTask(user.id(), connectorId, task.id());
            if (row.isPresent()) {
                ScheduledTaskStatusView status = switch (row.get().state()) {
                    case ACTIVE -> ScheduledTaskStatusView.ACTIVE;
                    case PAUSED -> ScheduledTaskStatusView.PAUSED;
                    case ARCHIVED -> ScheduledTaskStatusView.ARCHIVED;
                };
                states.add(new ScheduledTaskStateView(task.id(), task.title(), status));
            } else if (full) {
                states.add(new ScheduledTaskStateView(task.id(), task.title(), ScheduledTaskStatusView.LIMIT_REACHED));
            }
        }
        return List.copyOf(states);
    }


    /** 기동 직후 한 번 돈다. 기동을 막지 않게 백그라운드에서 돈다. */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (!properties.connectorTaskSweepEnabled()) {
            return;
        }
        try {
            backgroundTasks.start("connector-task-sweep", this::sweep);
        } catch (RuntimeException ex) {
            log.warn("플러그인 정기 작업의 돌기를 띄우지 못했다", ex);
        }
    }


    /** 매일 한 번 돈다. 플러그인 선언은 Control Plane 배포 없이 바뀌므로 이미 연결한 사용자의 빠진 작업을 다음 날 만든다. */
    @Scheduled(cron = "${assistant.task.connector-task-sweep-cron}", zone = "${assistant.service-time.zone}")
    public void scheduledSweep() {
        sweep();
    }


    /**
     * {@code READY} 연결마다 빠진 줄만 만들고 다시 켜지는 않는다. 평가 전용 사용자와 허용 목록에서 꺼진 사용자는 뺀다. 같은 돌기가
     * {@code DISCONNECTED} 연결의 켜진 줄을 멈춘다. 해제 뒤 멈추기가 실패한 줄을 고친다.
     */
    public void sweep() {
        final Map<String, List<ConnectorScheduledTask>> declared;
        try {
            declared = connectorManifests.read().stream()
                .filter(manifest -> !manifest.scheduledTasks().isEmpty())
                .collect(Collectors.toMap(ConnectorManifest::id, ConnectorManifest::scheduledTasks, (left, right) -> left));
        } catch (ApiException ex) {
            log.warn("플러그인 카탈로그를 읽지 못해 정기 작업 돌기를 건너뛴다");
            return;
        }
        for (ConnectorConnectionRef ref : connections.withStatus(ConnectionStatus.READY)) {
            List<ConnectorScheduledTask> found = declared.getOrDefault(ref.connectorId(), List.of());
            if (!found.isEmpty() && eligible(ref.userId())) {
                found.forEach(task -> ensureQuietly(ref.userId(), ref.connectorId(), task, false));
            }
        }
        for (ConnectorConnectionRef ref : connections.withStatus(ConnectionStatus.DISCONNECTED)) {
            try {
                pauseAll(ref.userId(), ref.connectorId());
            } catch (RuntimeException ex) {
                log.warn("해제된 연결의 정기 작업을 멈추지 못했다 connector={}", ref.connectorId(), ex);
            }
        }
    }


    private boolean eligible(Long userId) {
        return users.findById(userId).filter(user -> !user.evaluation() && !revocation.revoked(user.email())).isPresent();
    }


    private void ensureQuietly(Long userId, String connectorId, ConnectorScheduledTask declared, boolean resume) {
        try {
            transactions.executeWithoutResult(status -> ensure(userId, connectorId, declared, resume));
        } catch (DataIntegrityViolationException ex) {
            // 같은 연결의 다른 길이 먼저 만들었다. 유일 색인이 하나만 남긴다.
            log.debug("정기 작업 줄이 이미 있다 connector={} key={}", connectorId, declared.id());
        } catch (RuntimeException ex) {
            log.warn("정기 작업 줄을 만들지 못했다 connector={} key={}", connectorId, declared.id(), ex);
        }
    }


    private void ensure(Long userId, String connectorId, ConnectorScheduledTask declared, boolean resume) {
        AppUser owner = users.findByIdForUpdate(userId).orElse(null);
        if (owner == null) {
            return;
        }
        // 이 알림 뒤에 해제가 먼저 끝났으면 늦게 온 준비 알림이 만들거나 다시 켜지 않는다. 해제의 멈추기도 같은 사용자 행을 먼저 잠그므로,
        // 이 확인 뒤의 해제는 여기서 만들거나 켠 줄을 커밋 뒤에 멈춘다.
        if (!connections.ready(userId, connectorId)) {
            return;
        }
        Instant now = clock.instant();
        // 사람의 지움과 고침은 작업 줄만 잠그므로, 다시 켤 줄도 작업 줄 잠금으로 읽어야 그 변경을 오래된 값으로 덮어쓰지 않는다.
        // 줄이 있을 때만 잠근다. 없는 줄을 잠그면 MySQL 이 빈 자리를 잠가, 첫 작업을 만드는 다른 사용자와 교착한다.
        Optional<Task> existing = tasks.existsByConnectorTask(userId, connectorId, declared.id())
            ? tasks.findByConnectorTaskForUpdate(userId, connectorId, declared.id())
            : Optional.empty();
        if (existing.isPresent()) {
            if (resume) {
                Task task = existing.get();
                task.resumeForConnector(nextOf(task, now));
            }
            return;
        }
        if (tasks.countByOwnerUserIdAndKindInAndStateNot(userId, TaskKind.USER_KINDS, TaskState.ARCHIVED) >= properties.maxPerUser()) {
            log.info("작업 수 상한이라 정기 작업을 만들지 않았다 connector={} key={}", connectorId, declared.id());
            return;
        }
        Optional<Agent> primary = primaryAgents.of(currentUser(owner));
        Instant next = firstFire(declared, now, properties.minInterval());
        if (primary.isEmpty() || next == null) {
            return;
        }
        Task task = Task.fromConnector(userId, primary.get().id(), connectorId, declared.id(), declared.title(), declared.instruction());
        task.reschedule(TriggerType.CRON, declared.cron(), null, next);
        task.changeMissedPolicy(MissedPolicy.SKIP);
        tasks.saveAndFlush(task);
    }


    /**
     * 선언한 cron 의 지금 뒤 첫 시각이다. 뜻이 틀리거나, 다시 오지 않거나, 사람이 만드는 작업처럼 반복 간격이 {@code minInterval} 보다 짧은
     * cron 이면 로그를 남기고 null 이다. 잦은 선언 하나가 사용자의 하루 발화 한도를 먼저 쓰지 않게 한다.
     */
    private Instant firstFire(ConnectorScheduledTask declared, Instant now, Duration minInterval) {
        try {
            CronExpression cron = TaskSchedule.parseCron(declared.cron());
            TaskSchedule.requireMinInterval(cron, serviceTime.zone(), now, minInterval);
            Instant next = TaskSchedule.nextAfter(cron, serviceTime.zone(), now);
            if (next == null) {
                log.warn("다시 오지 않는 cron 이라 정기 작업을 만들지 않았다 key={}", declared.id());
            }
            return next;
        } catch (ApiException ex) {
            log.warn("cron 이 틀렸거나 반복 간격이 너무 짧아 정기 작업을 만들지 않았다 key={}", declared.id());
            return null;
        }
    }


    /** 사람이 고쳤을 수 있는 그 줄의 시각으로 지금 뒤 첫 시각을 낸다. 지난 한 번 시각이거나 종료일이 지났으면 null 이다. */
    private Instant nextOf(Task task, Instant now) {
        if (task.type() == TriggerType.ONCE) {
            return task.fireAt() != null && task.fireAt().isAfter(now) ? task.fireAt() : null;
        }
        return TaskSchedule.nextUntil(TaskSchedule.parseCron(task.cronExpr()), serviceTime.zone(), now, task.endDate());
    }


    /**
     * 사용자 행과 작업 줄을 잠근 뒤 연결이 아직 준비되지 않았을 때만 멈춘다. 해제 목록을 읽은 돌기나 늦게 온 해제 알림이 그 사이 다시 연결한
     * 연결의 작업을 멈추지 않게 한다. 만들기와 다시 켜기도 같은 사용자 행을 잠그므로, 이 확인 뒤에 준비된 연결은 이 멈춤이 커밋된 뒤 다시 켠다.
     */
    private void pauseAll(Long userId, String connectorId) {
        transactions.executeWithoutResult(status -> {
            // 만들기와 같은 사용자 행을 먼저 잠근다. 연결이 준비됐다고 본 만들기가 진행 중이면 그 커밋을 기다려 새 줄까지 멈춘다.
            if (users.findByIdForUpdate(userId).isEmpty()) {
                return;
            }
            Instant now = clock.instant();
            List<Task> found = tasks.findByConnectorForUpdate(userId, connectorId);
            if (found.isEmpty() || connections.ready(userId, connectorId)) {
                return;
            }
            found.forEach(task -> task.pauseForConnector(now));
        });
    }


    /**
     * 맡을 곳을 정한다. 카탈로그는 읽었는데 그 플러그인이나 선언이 빠졌으면 빈 값이다. 그때는 보통 작업처럼 기본 비서의 turn 으로 지시를 돌린다.
     */
    public Optional<ConnectorTaskRoute> route(CurrentUser owner, String connectorId, String taskKey) {
        try {
            Optional<ConnectorScheduledTask> declared = connectorManifests.find(connectorId)
                .flatMap(manifest -> manifest.scheduledTasks().stream().filter(task -> task.id().equals(taskKey)).findFirst());
            return declared.map(task -> routeOf(owner, connectorId, task.skill()));
        } catch (RuntimeException ex) {
            log.warn("연결이 만든 작업의 맡을 곳을 정하지 못했다 connector={} error={}", connectorId, ex.getClass().getSimpleName());
            return Optional.of(new ConnectorTaskRoute(Kind.FAILED, null, null));
        }
    }


    private ConnectorTaskRoute routeOf(CurrentUser owner, String connectorId, String skill) {
        Set<Long> bound = new HashSet<>(connections.readyBoundAgentIds(owner.id(), connectorId));
        Optional<Agent> specialist = skillDelegations.delegable(owner).stream()
            .filter(agent -> bound.contains(agent.id()))
            .min(Comparator.comparing(Agent::id));
        if (specialist.isPresent()) {
            return new ConnectorTaskRoute(Kind.DELEGATE, specialist.get(), skill);
        }
        Optional<Agent> primary = primaryAgents.of(owner).filter(agent -> bound.contains(agent.id()));
        if (primary.isPresent() && skillCommands.enabledNames(primary.get()).contains(skill)) {
            return new ConnectorTaskRoute(Kind.PRIMARY_SKILL, null, skill);
        }
        return new ConnectorTaskRoute(Kind.UNAVAILABLE, null, skill);
    }


    /**
     * 입력 끝에 붙일 두 줄이다. 이번 발화의 시작 시각과, 같은 연결 설정에서 성공한 앞선 발화의 시작 시각이다. 연결의 칸 값이 바뀐 뒤 성공한 발화가
     * 없으면 「없음」 이다(설계의 「발화」 입력 행). 앞의 빈 줄 하나와 함께 낸다.
     */
    public String timeLines(Long ownerId, String connectorId, Long taskId, Long runId, Instant startedAt, ZoneId zone) {
        Instant after = connections.settingsChangedAt(ownerId, connectorId).orElse(Instant.EPOCH);
        Instant previous = runs.findLatestStartedAt(taskId, runId, TaskRunStatus.SUCCEEDED, after);
        return "\n\n이번 실행 시각: " + TIME.format(startedAt.atZone(zone))
            + "\n직전 실행 시각: " + (previous == null ? "없음" : TIME.format(previous.atZone(zone)));
    }


    private static CurrentUser currentUser(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }
}
