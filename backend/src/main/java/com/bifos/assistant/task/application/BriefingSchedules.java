package com.bifos.assistant.task.application;

import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.briefing.application.BriefingConnections;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.dto.BriefingSetting;
import com.bifos.assistant.task.config.TaskProperties;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.user.application.port.FirstSignInListener;
import com.bifos.assistant.user.application.port.SignInRevocation;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사용자마다 하나인 아침 브리핑 일정({@code task.kind = BRIEFING})을 만들고 바꾼다(ADR-20261130 / morning-briefing).
 *
 * <p>규칙은 {@code docs/features/proactive/proactive/README.md} 의 「아침 브리핑」 이 갖는다. 줄이 없는 사용자에게만 켜짐 07:00(Asia/Seoul) 줄을 만든다.
 * 끈 사용자({@code PAUSED})는 다시 켜지 않는다. 첫 로그인과 Control Plane 기동 직후가 줄을 만드는 때다. SQL 로 채우지 않아 다음 예정
 * 시각 계산과 기본 비서 찾기가 이 클래스 한 곳에 있다. 사용자마다 하나는 생성 열의 유일 색인이 지킨다.
 */
@Slf4j
@Service
@Order(100)
@RequiredArgsConstructor
public class BriefingSchedules implements FirstSignInListener {

    /** 브리핑 시각의 시간대다. 대화방의 날짜 판정과 같다(spec DECISION33). */
    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    static final String DEFAULT_TIME = "07:00";
    static final String TITLE = "아침 브리핑";

    private final BriefingConnections connections;
    private final TaskRepository tasks;
    private final AppUserRepository users;
    private final SignInRevocation revocation;
    private final PrimaryAgents primaryAgents;
    private final TransactionTemplate transactions;
    private final BackgroundTasks backgroundTasks;
    private final TaskProperties properties;
    private final Clock clock;


    /** 첫 로그인의 사용자 저장이 커밋된 뒤 브리핑 줄을 만든다. 실패해도 로그인을 막지 않는다. 다음 기동이 다시 만든다. */
    @Override
    public void onUserCreated(AppUser created, String email) {
        if (properties.briefingAutoCreate()) {
            ensureAfterCommit(created.id());
        }
    }


    /**
     * 지금 트랜잭션이 커밋된 뒤 백그라운드 작업의 새 트랜잭션에서 그 사용자의 브리핑 줄을 만든다. 트랜잭션이 없으면 곧바로 띄운다. 커밋 뒤 콜백
     * 안에서는 끝난 트랜잭션에 참여하게 되므로 그 자리에서 쓰지 않는다.
     */
    public void ensureAfterCommit(Long userId) {
        Runnable work = () -> {
            try {
                backgroundTasks.start("briefing-first-" + userId, () -> ensureQuietly(userId));
            } catch (RuntimeException ex) {
                log.warn("아침 브리핑 줄을 만드는 작업을 띄우지 못했다 userId={}", userId, ex);
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            work.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                work.run();
            }
        });
    }


    /** 기동 직후 한 번, 브리핑 줄이 없는 사용자에게 만든다. 기동을 막지 않게 백그라운드에서 돈다. */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (!properties.briefingAutoCreate()) {
            return;
        }
        try {
            backgroundTasks.start("briefing-ensure", this::ensureAll);
        } catch (RuntimeException ex) {
            log.warn("아침 브리핑 줄을 만드는 작업을 띄우지 못했다", ex);
        }
    }


    void ensureAll() {
        Set<Long> having = new HashSet<>(tasks.findOwnerIdsByKind(TaskKind.BRIEFING));
        for (AppUser user : users.findAll()) {
            if (!having.contains(user.id())) {
                ensureQuietly(user.id());
            }
        }
    }


    private void ensureQuietly(Long userId) {
        try {
            ensure(userId);
        } catch (RuntimeException ex) {
            log.warn("아침 브리핑 줄을 만들지 못했다 userId={}", userId, ex);
        }
    }


    /**
     * 그 사용자의 브리핑 줄을 돌려준다. 없으면 켜짐 07:00 줄을 만든다. 평가 전용 사용자, 허용 목록에서 꺼진 사용자, 기본 비서가 없는 사용자는
     * 만들지 않고 빈 값이다. 두 곳이 함께 만들면 유일 색인이 하나만 남기고 진 쪽은 남은 줄을 읽는다.
     */
    public Optional<Task> ensure(Long userId) {
        Optional<Task> existing = transactions.execute(status -> tasks.findFirstByOwnerUserIdAndKind(userId, TaskKind.BRIEFING));
        if (existing.isPresent()) {
            return existing;
        }
        try {
            return transactions.execute(status -> create(userId));
        } catch (DataIntegrityViolationException ex) {
            return transactions.execute(status -> tasks.findFirstByOwnerUserIdAndKind(userId, TaskKind.BRIEFING));
        }
    }


    private Optional<Task> create(Long userId) {
        AppUser user = users.findById(userId).orElse(null);
        if (user == null || user.evaluation() || revocation.revoked(user.email())) {
            return Optional.empty();
        }
        Optional<Agent> primary = primaryAgents.of(owner(user));
        if (primary.isEmpty()) {
            return Optional.empty();
        }
        Task task = Task.briefing(userId, primary.get().id(), TITLE);
        schedule(task, ProactiveScheduleService.parseTime(DEFAULT_TIME), clock.instant());
        task.changeMissedPolicy(MissedPolicy.SKIP);
        return Optional.of(tasks.saveAndFlush(task));
    }


    /** 요청자의 브리핑 설정이다. 줄이 없으면 만든 뒤 읽는다. 만들 수 없으면 {@code AGENT_NOT_FOUND} 다. */
    public BriefingSetting get(CurrentUser user) {
        return view(ensure(user.id()).orElseThrow(BriefingSchedules::unavailable));
    }


    /** 켜짐과 시각을 바꾸고 다음 예정 시각을 다시 계산한다. 작업 줄 잠금으로 발화와 순서를 정한다. */
    public BriefingSetting update(CurrentUser user, boolean enabled, String time) {
        LocalTime localTime = ProactiveScheduleService.parseTime(time);
        ensure(user.id()).orElseThrow(BriefingSchedules::unavailable);
        return transactions.execute(status -> {
            Task task = tasks.findByOwnerUserIdAndKindForUpdate(user.id(), TaskKind.BRIEFING)
                .orElseThrow(BriefingSchedules::unavailable);
            schedule(task, localTime, clock.instant());
            task.changeCheckEnabled(enabled);
            return view(tasks.save(task));
        });
    }


    private static void schedule(Task task, LocalTime time, Instant now) {
        String cron = ProactiveScheduleService.cron(time);
        task.reschedule(TriggerType.CRON, cron, null, ZONE, TaskSchedule.nextAfter(TaskSchedule.parseCron(cron), ZONE, now));
    }


    private static BriefingSetting view(Task task) {
        boolean enabled = task.state() == TaskState.ACTIVE;
        return new BriefingSetting(enabled, ProactiveScheduleService.timeOf(task), task.timeZone(), enabled ? task.nextFireAt() : null);
    }


    private static CurrentUser owner(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private static ApiException unavailable() {
        return new ApiException(ErrorCode.AGENT_NOT_FOUND, "this user has no primary assistant for the morning briefing");
    }


    public void updateConnector(long userId, String connectorId, boolean enabled) {
        connections.update(userId, connectorId, enabled);
    }


    public BriefingSetting withConnectors(long userId, BriefingSetting schedule) {
        List<BriefingSetting.Connector> rows = connections.catalog().map(catalog -> connections.ready(userId).stream()
            .filter(connection -> catalog.containsKey(connection.connectorId()))
            .map(connection -> row(connection, catalog.get(connection.connectorId())))
            .sorted(Comparator.comparing(BriefingSetting.Connector::title).thenComparing(BriefingSetting.Connector::connectorId))
            .toList()).orElse(null);
        return new BriefingSetting(schedule.enabled(), schedule.time(), schedule.timezone(), schedule.nextFireAt(), rows);
    }


    private static BriefingSetting.Connector row(ConnectorConnection connection, ConnectorManifest manifest) {
        String tool = manifest.briefing() == null ? null : manifest.briefing().tool();
        String summary = manifest.tools().stream()
            .filter(each -> each.name().equals(tool))
            .findFirst().map(ConnectorTool::summary).orElse(null);
        return new BriefingSetting.Connector(manifest.id(), manifest.title(), summary, connection.briefingEnabled());
    }
}
