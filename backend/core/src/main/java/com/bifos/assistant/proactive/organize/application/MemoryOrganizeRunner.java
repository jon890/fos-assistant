package com.bifos.assistant.proactive.organize.application;

import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.application.dto.AgentMemoryGrants;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.nextturn.application.RoomNotices;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.feedback.application.MaintenanceEventLog;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.memory.application.MemoryCaptureLimit;
import com.bifos.assistant.memory.application.MemoryOrganizing;
import com.bifos.assistant.memory.application.dto.OrganizeChanges;
import com.bifos.assistant.memory.application.dto.OrganizeScope;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.proactive.organize.config.MemoryOrganizeProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 하루 정리 실행기다(ADR-20261204 / memory-job-runs). 규칙은 {@code docs/features/memory/memory-capture-rules/design.md} 의 「하루 정리(PR2)」 와
 * 「하루 정리 실행」 이 갖는다.
 *
 * <p>한 시간마다 한 차례 돈다. 한 차례는 먼저 그날 끝난 정리를 마무리하고(성공한 실행의 영역 집합의 남은 제안 지우기, 더 열 것이 없는 사용자의 그날 알림 줄),
 * 도는 정리가 없을 때만 사용자의 실행 하나를 골라 그 영역마다 코드 단계를 돌린 뒤 그 사용자의 기본 비서로 살펴보기 계기 {@code MEMORY_ORGANIZE} 를 연다. 한 번에
 * 하나만 연다. 실행은 사용자마다 둘이다. 전체 실행은 기본 비서가 받는 영역 전부를 보고({@code target_collection} 이 null), 기본 비서가 받지 않는 신원 영역은 그
 * 영역만 보는 실행을 따로 연다(ADR-20261214 / memory-organize-all-areas). 끝남을 사건이 아니라 다음 차례에서 보므로 서버가 다시 떠 기동 정리가 닫은 실행도 같은 길로 정리된다. 실행마다 새 점검 자리라 새 Hermes session 을 쓰고,
 * 그 자리를 닫으면 대화 정리가 그 session 을 지운다.
 *
 * <ul>
 * <li>그날 성공한 줄이 있거나, 그날 실패한 줄이 {@link #MAX_ATTEMPTS} 개면 그 실행은 그날 열지 않는다. 배포 전의 영역별 줄은 전체 실행의 셈에 들지 않는다
 * <li>영역 가운데 하나라도 남은 제안이 있거나, 마지막 성공 뒤 바뀐 문서가 있거나, 한 번도 정리하지 않았거나, 마지막 성공 날에 하루 상한을 다 썼으면 정리가 필요하다
 * <li>그날 하루 상한을 다 쓴 사용자는 더 열지 않는다
 * <li>기본 비서가 없거나, 판정 plugin 이 없거나, 사용자가 자리를 쥐고 있으면 그 사용자를 건너뛰고 다음 사용자를 본다. 시도로 세지 않아 다음 차례에 다시 본다
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryOrganizeRunner {

    /** 한 실행 종류를 하루에 여는 시도의 상한이다. 이 수만큼 실패하면 그날은 더 열지 않는다. */
    static final int MAX_ATTEMPTS = 3;
    /** 그날 알림 줄 끝의 링크다. 같은 날 알림 줄을 한 번만 남기려고 이 끝맺음으로 찾는다. */
    static final String LINK = " [정리한 기억 보기](/memory)";

    private final LiveProperties<MemoryOrganizeProperties> properties;
    private final ProactiveCheckRepository checks;
    private final ProactiveCheckService proactiveChecks;
    private final AppUserRepository users;
    private final PrimaryAgents primaryAgents;
    private final HermesConnectorClient installs;
    private final UserExecutionLimiter limiter;
    private final AgentExecutionRepository executions;
    private final MemoryOrganizing organizing;
    private final MaintenanceEventLog maintenanceEvents;
    private final MemoryCaptureLimit limit;
    private final RoomNotices roomNotices;
    private final DeployIntake intake;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    @Scheduled(cron = "${assistant.memory-organize.cron:0 41 * * * *}")
    public void runScheduled() {
        try {
            runOnce();
        } catch (RuntimeException ex) {
            log.warn("하루 정리 차례가 실패했다 reason={}", ex.getClass().getSimpleName(), ex);
        }
    }


    /** 한 차례다. 끈 설정이면 아무것도 하지 않는다. */
    public void runOnce() {
        runFor(users.findAll());
    }


    /** 정한 사용자만 보는 한 차례다. 다른 사용자의 줄을 건드리지 않고 실행기를 확인하는 검사가 쓴다. */
    public void runFor(List<AppUser> candidates) {
        if (!properties.current().enabled()) {
            return;
        }
        Instant dayStart = dayStart();
        // 어제 시작해 자정 뒤에 끝난 정리도 마무리하려고 하루 앞부터 본다. 새 제안은 생기지 않으므로 다시 지워도 같다
        List<ProactiveCheck> recent = checks.findByTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(
            CheckTrigger.MEMORY_ORGANIZE, dayStart.minus(Duration.ofDays(1)));
        boolean running = recent.stream().anyMatch(this::stillRunning)
            || !checks.findByTriggerAndStatusOrderByIdAsc(CheckTrigger.MEMORY_ORGANIZE, CheckStatus.RUNNING).isEmpty();
        // 그 실행을 열 때 남긴 영역 집합으로 지운다. 실행 뒤 붙인 영역의 제안은 그 실행이 보지 않았다
        recent.stream().filter(check -> check.status() == CheckStatus.SUCCEEDED && !stillRunning(check))
            .forEach(check -> organizing.deleteProposals(check.userId(), check.organizeCollections(), check.startedAt()));
        if (running) {
            return;
        }
        Optional<Admission> admitted = intake.admitAuto();
        if (admitted.isEmpty()) {
            log.info("배포 중이라 하루 정리를 풀린 뒤로 미룬다");
            return;
        }
        try (Admission admission = admitted.get()) {
            for (AppUser user : candidates) {
                CurrentUser owner = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
                Optional<Agent> primary = primaryAgents.of(owner);
                Set<String> allAreas = primary.map(agent -> organizing.allAreasOf(agent.id())).orElse(Set.of());
                List<OrganizeRun> needed = needed(user.id(), allAreas, dayStart);
                if (needed.isEmpty()) {
                    notifyIfDone(user.id(), dayStart);
                } else if (primary.isPresent() && start(owner, primary.get(), needed.getFirst())) {
                    return;
                }
            }
        }
    }


    /**
     * 하루 정리 실행 하나의 범위다.
     *
     * @param collection 영역 하나만 보는 실행의 영역. 전체 실행은 null 이다
     * @param collections 그 실행이 읽고 쓰는 영역 집합
     */
    private record OrganizeRun(String collection, Set<String> collections) {
    }


    /** 그 사용자의 그날 열 실행이다. 전체 실행이 먼저다. 그날 하루 상한을 다 썼으면 비어 있다. */
    List<OrganizeRun> needed(Long userId, Set<String> allAreas, Instant dayStart) {
        List<ProactiveCheck> today = checks.findByUserIdAndTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(
            userId, CheckTrigger.MEMORY_ORGANIZE, dayStart);
        // 자정을 넘겨 도는 어제 실행이 자정 뒤 남긴 기록도 오늘 상한에 센다
        Set<Long> recentRoots = roots(checks.findByUserIdAndTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(
            userId, CheckTrigger.MEMORY_ORGANIZE, dayStart.minus(Duration.ofDays(1))));
        if (capped(recentRoots, dayStart)) {
            return List.of();
        }
        List<OrganizeRun> runs = new ArrayList<>();
        List<String> withRows = organizing.collectionsOf(userId);
        // 전체 실행은 개인 줄이 있는 영역 하나라도 정리가 필요하면 연다. 실행은 줄이 없는 영역도 받아 그리로 옮길 수 있다
        // 배포 전의 영역별 줄은 셈에도 마지막 성공에도 들지 않는다
        if (!allAreas.isEmpty() && openToday(today.stream().filter(ProactiveCheck::organizesAllAreas).toList())) {
            Optional<ProactiveCheck> last = checks.findFirstByUserIdAndTriggerAndTargetCollectionIsNullAndStatusOrderByIdDesc(
                userId, CheckTrigger.MEMORY_ORGANIZE, CheckStatus.SUCCEEDED);
            if (withRows.stream().filter(allAreas::contains).anyMatch(collection -> needsOrganizing(userId, collection, last))) {
                runs.add(new OrganizeRun(null, allAreas));
            }
        }
        // 기본 비서가 받지 않는 신원 영역은 그 영역만 보는 실행으로 따로 연다. 그 실행은 신원 영역 밖으로 옮기지 못한다
        String identity = AgentMemoryGrants.IDENTITY;
        if (!allAreas.contains(identity) && withRows.contains(identity)
            && openToday(today.stream().filter(check -> identity.equals(check.targetCollection())).toList())) {
            Optional<ProactiveCheck> last = checks.findFirstByUserIdAndTriggerAndTargetCollectionAndStatusOrderByIdDesc(
                userId, CheckTrigger.MEMORY_ORGANIZE, identity, CheckStatus.SUCCEEDED);
            if (needsOrganizing(userId, identity, last)) {
                runs.add(new OrganizeRun(identity, Set.of(identity)));
            }
        }
        return runs;
    }


    /** 그 실행 종류의 그날 줄들이 아직 성공하지 않았고 실패가 상한 아래다. */
    private static boolean openToday(List<ProactiveCheck> mine) {
        return mine.stream().noneMatch(check -> check.status() == CheckStatus.SUCCEEDED)
            && mine.stream().filter(check -> check.status() != CheckStatus.RUNNING).count() < MAX_ATTEMPTS;
    }


    /**
     * 그 영역에 남은 제안이나 쓰는 중인 문서가 있거나, 그 실행 종류의 마지막 성공 뒤 바뀐 문서가 있거나, 한 번도 정리하지 않았거나, 마지막 성공 날에 상한을 다 썼다.
     *
     * @param last 그 실행 종류의 마지막 성공. 전체 실행은 {@code target_collection} 이 null 인 줄이다
     */
    private boolean needsOrganizing(Long userId, String collection, Optional<ProactiveCheck> last) {
        // 날짜에 따라 끝나는 일과 지난 마감을 보려고 쓰는 중인 문서가 있으면 날마다 연다(설계 「자동 보관(PR3)」)
        if (last.isEmpty() || organizing.hasProposals(userId, collection) || organizing.hasActiveTopics(userId, collection)) {
            return true;
        }
        // 끝난 때가 아니라 시작한 때부터 본다. 코드 단계와 모델이 문서를 읽은 뒤 화면에서 바꾼 문서도 다음 정리가 다시 본다
        if (organizing.changedSince(userId, collection, last.get().startedAt())) {
            return true;
        }
        Instant lastDay = dayOf(last.get().startedAt());
        return capped(roots(checks.findByUserIdAndTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(
            userId, CheckTrigger.MEMORY_ORGANIZE, lastDay).stream().filter(check -> check.startedAt().isBefore(lastDay.plusSeconds(86_400))).toList()), lastDay);
    }


    /** 그 실행들이 {@code since} 뒤 남긴 합치기와 보관이 하루 상한에 닿았다. */
    private boolean capped(Set<Long> roots, Instant since) {
        return limit.organizeCount(new OrganizeScope(Set.of(), roots, since)) >= MemoryCaptureLimit.ORGANIZE_DAILY_MAX;
    }


    /** 그 사용자의 실행 하나를 연다. 열었으면 참이다. 건너뛰었으면 거짓이고 다음 사용자를 본다. */
    private boolean start(CurrentUser owner, Agent primary, OrganizeRun run) {
        if (!guarded(primary) || limiter.used(owner.id()) > 0) {
            return false;
        }
        try {
            run.collections().stream().sorted().forEach(collection -> organizing.clean(owner.id(), collection));
            proactiveChecks.startMemoryOrganize(owner, primary.code(), run.collection(), run.collections(), check -> {
            });
            log.info("하루 정리를 열었다 userId={} collection={} collections={}", owner.id(), run.collection(), run.collections());
            return true;
        } catch (ApiException ex) {
            // 바쁨, 꺼진 비서, 살펴보기를 할 수 없는 상태는 다음 차례에 다시 본다
            log.info("하루 정리를 열지 못했다 userId={} code={}", owner.id(), ex.code());
            return false;
        }
    }


    /**
     * 더 열 실행이 없는 사용자에게 그날 알림 줄을 한 번 남긴다. 그날의 하루 정리와 정비 작업의 규칙 보관을 함께 센다. 하루 정리를 열지 않은 사용자도 규칙 보관이
     * 있으면 받는다. 바뀐 것이 없으면 남기지 않는다. 바뀐 것이 보관뿐이면 보관한 수를 알린다.
     */
    private void notifyIfDone(Long userId, Instant dayStart) {
        List<ProactiveCheck> today = checks.findByUserIdAndTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(
            userId, CheckTrigger.MEMORY_ORGANIZE, dayStart);
        long ruleArchived = maintenanceEvents.appliedSince(userId, dayStart);
        if (today.isEmpty() && ruleArchived == 0) {
            return;
        }
        OrganizeChanges changes = organizing.changesOn(userId, roots(today), ruleArchived, dayStart);
        if (!changes.any() || roomNotices.postedSince(userId, LINK, dayStart)) {
            return;
        }
        String text = changes.archivedOnly() ? "기억 " + changes.archived() + "개를 보관했어요" : "기억을 정리했어요";
        roomNotices.post(userId, text + LINK);
        log.info("하루 정리 알림 줄을 남겼다 userId={} archived={} others={}", userId, changes.archived(), changes.others());
    }


    /**
     * 살펴보기 줄이 돌거나, 닫혔어도 루트 실행이 아직 돈다. 서버가 다시 뜨면 기동 정리가 줄만 닫고 다시 붙은 turn 은 상한까지 돈다. 그 turn 이 끝나기 전에 제안을
     * 지우거나 새 정리를 열지 않는다.
     */
    private boolean stillRunning(ProactiveCheck check) {
        return check.status() == CheckStatus.RUNNING || check.rootExecutionId() != null && executions.findById(check.rootExecutionId())
            .map(execution -> execution.status() == ExecutionStatus.RUNNING)
            .orElse(false);
    }


    private static Set<Long> roots(List<ProactiveCheck> rows) {
        return rows.stream().map(ProactiveCheck::rootExecutionId).filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
    }


    /** 그 profile 에 판정 plugin 이 있는가. 없거나 읽지 못하면 위험한 도구를 막을 수 없어 열지 않는다. */
    private boolean guarded(Agent agent) {
        try {
            return installs.readToolGuard(agent.hermesProfile());
        } catch (RuntimeException ex) {
            log.warn("하루 정리의 판정 plugin 을 읽지 못했다 agentId={}", agent.id(), ex);
            return false;
        }
    }


    private Instant dayStart() {
        return dayOf(clock.instant());
    }


    private Instant dayOf(Instant at) {
        LocalDate day = at.atZone(serviceTime.zone()).toLocalDate();
        return day.atStartOfDay(serviceTime.zone()).toInstant();
    }
}
