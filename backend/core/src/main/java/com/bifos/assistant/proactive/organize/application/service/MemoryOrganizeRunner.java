package com.bifos.assistant.proactive.organize.application.service;

import com.bifos.assistant.agent.application.PrimaryAgents;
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
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.proactive.check.memoryjob.application.service.MemoryOrganizeProgress;
import com.bifos.assistant.proactive.organize.config.MemoryOrganizeProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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
 * 하나만 연다. 사용자마다 실행 하나가 신원까지 모든 영역을 본다. 끝남을 사건이 아니라 다음 차례에서 보므로 서버가 다시 떠 기동 정리가 닫은 실행도 같은 길로 정리된다. 실행마다 새 점검 자리라 새 Hermes session 을 쓰고,
 * 그 자리를 닫으면 대화 정리가 그 session 을 지운다.
 *
 * <ul>
 * <li>그날 성공한 줄이 있거나, 그날 실패한 줄이 {@link #MAX_ATTEMPTS} 개면 그날 열지 않는다
 * <li>모델 한도로 실패한 줄이 있거나, 상한에 멈춘 마지막 줄이 새로 읽은 문서가 없으면 그날 더 열지 않는다. 새로 읽은 문서가 있으면 다음 차례가 남은 문서부터 이어 한다
 * <li>영역 가운데 하나라도 남은 제안이 있거나, 마지막 성공 뒤 바뀐 문서가 있거나, 한 번도 정리하지 않았거나, 마지막 성공 날에 하루 상한을 다 썼으면 정리가 필요하다
 * <li>그날 하루 상한을 다 쓴 사용자는 더 열지 않는다
 * <li>기본 비서가 없거나, 판정 plugin 이 없거나, 사용자가 자리를 쥐고 있으면 그 사용자를 건너뛰고 다음 사용자를 본다. 시도로 세지 않아 다음 차례에 다시 본다
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryOrganizeRunner {

    /** 사용자마다 하루에 여는 시도의 상한이다. 이 수만큼 실패하면 그날은 더 열지 않는다. */
    static final int MAX_ATTEMPTS = 3;
    /** 모델 한도로 끝난 실행의 오류 코드다. Hermes 는 제공자의 한도가 풀리는 때를 주지 않고, 공용 하루 한도는 다음 0시에 풀려 다음 날 다시 연다. */
    private static final Set<String> QUOTA_CODES = Set.of(
        ErrorCode.MODEL_QUOTA_EXHAUSTED.name(), ErrorCode.PROVIDER_BLOCKED.name(), ErrorCode.SHARED_QUOTA_EXHAUSTED.name());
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
    private final MemoryOrganizeProgress progress;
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
        // 하루 한도로 건너뛴 줄은 모델이 제안을 보지 않았으므로 뺀다
        recent.stream().filter(check -> check.status() == CheckStatus.SUCCEEDED && check.skippedReason() == null && !stillRunning(check))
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
                Set<String> allAreas = primary.map(agent -> organizing.allAreasOf(owner, agent.id())).orElse(Set.of());
                if (!needed(user.id(), allAreas, dayStart)) {
                    notifyIfDone(user.id(), dayStart);
                } else if (start(owner, primary.orElseThrow(), allAreas)) {
                    return;
                }
            }
        }
    }


    /** 그 사용자의 정리를 그날 더 열어야 하는가. 받는 영역이 없거나(기본 비서가 없다) 그날 하루 상한을 다 썼으면 거짓이다. */
    boolean needed(Long userId, Set<String> allAreas, Instant dayStart) {
        List<ProactiveCheck> today = checks.findByUserIdAndTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(
            userId, CheckTrigger.MEMORY_ORGANIZE, dayStart);
        // 자정을 넘겨 도는 어제 실행이 자정 뒤 남긴 기록도 오늘 상한에 센다
        Set<Long> recentRoots = roots(checks.findByUserIdAndTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(
            userId, CheckTrigger.MEMORY_ORGANIZE, dayStart.minus(Duration.ofDays(1))));
        if (capped(recentRoots, dayStart)) {
            return false;
        }
        if (allAreas.isEmpty() || !openToday(today)) {
            return false;
        }
        // 개인 줄이 있는 영역 하나라도 정리가 필요하면 연다. 실행은 줄이 없는 영역도 받아 그리로 옮길 수 있다
        Optional<ProactiveCheck> last = checks.findFirstByUserIdAndTriggerAndStatusAndSkippedReasonIsNullOrderByIdDesc(
            userId, CheckTrigger.MEMORY_ORGANIZE, CheckStatus.SUCCEEDED);
        return organizing.collectionsOf(userId).stream().anyMatch(collection -> needsOrganizing(userId, collection, last));
    }


    /**
     * 그날 줄들이 아직 성공하지 않았고 실패가 상한 아래다. 같은 조건으로 되풀이할 실행은 다음 날로 미룬다. 모델 한도가 찬 날과, 상한에 멈춘 마지막 실행이 새로 읽은 문서가
     * 없는 날이다.
     */
    private boolean openToday(List<ProactiveCheck> mine) {
        if (mine.stream().anyMatch(check -> check.errorCode() != null && QUOTA_CODES.contains(check.errorCode()))) {
            return false;
        }
        if (!mine.isEmpty() && mine.getLast().stoppedByLimit() && !progress.advanced(mine.getLast())) {
            return false;
        }
        return mine.stream().noneMatch(check -> check.status() == CheckStatus.SUCCEEDED)
            && mine.stream().filter(check -> check.status() != CheckStatus.RUNNING).count() < MAX_ATTEMPTS;
    }


    /**
     * 그 영역에 남은 제안이나 쓰는 중인 문서가 있거나, 마지막 성공 뒤 바뀐 문서가 있거나, 한 번도 정리하지 않았거나, 마지막 성공 날에 상한을 다 썼다.
     *
     * @param last 그 사용자의 마지막 성공한 정리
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
    private boolean start(CurrentUser owner, Agent primary, Set<String> areas) {
        if (!guarded(primary) || limiter.used(owner.id()) > 0) {
            return false;
        }
        try {
            areas.stream().sorted().forEach(collection -> organizing.clean(owner.id(), collection));
            proactiveChecks.startMemoryOrganize(owner, primary.code(), areas, check -> {
            });
            log.info("하루 정리를 열었다 userId={} collections={}", owner.id(), areas);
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
