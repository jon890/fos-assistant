package com.bifos.assistant.proactive.organize.application.service;

import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.memory.userprofile.application.UserProfileSeeding;
import com.bifos.assistant.memory.userprofile.application.dto.SeedBatch;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.proactive.check.memoryjob.application.service.ProfileSeedTurns;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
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
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 사용자 프로필 처음 나누기와 다시 나누기 실행기다. 규칙은 {@code docs/features/memory/user-profile/design.md} 의 「처음 나누기(PR2)」, 「다시 나누기」,
 * 설계 DECISION9 가 갖고, 실행 방식은 하루 정리와 같다(ADR-20261204 / memory-job-runs). 스위치는 하루 정리의 {@code enabled} 를 함께 따른다.
 *
 * <p>한 차례는 도는 실행이 없을 때만 사용자 한 명의 묶음 하나를 골라 그 사용자의 기본 비서로 계기 {@code PROFILE_SEED} 를 연다. 대상 고르기와 결과 적기는
 * {@link UserProfileSeeding} 이 한다. 모델이 필요 없는 사용자(평가 전용 사용자, 나눌 기억이 없는 사용자, 끝낼 차례인 사용자)는 고르면서 그 자리에서 끝낸다.
 *
 * <ul>
 * <li>그날 실패하거나 결과 블록을 읽지 못한 실행이 {@link #MAX_ATTEMPTS} 개인 사용자는 그날 더 열지 않는다
 * <li>기본 비서나 판정 plugin 이 없거나, 사용자가 자리를 쥐고 있으면 그 사용자를 건너뛴다. 시도로 세지 않아 다음 차례에 다시 본다
 * <li>열 때 그 사용자의 {@code seed.attempts} 를 하나 올리고, 결과를 적으면 0 으로 되돌린다. 실행이 실패하면 그 수가 남고 프로필은 꺼진 채다
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProfileSeedRunner {

    /** 한 사용자를 하루에 다시 여는 실패의 상한이다. */
    static final int MAX_ATTEMPTS = 3;

    private final LiveProperties<MemoryOrganizeProperties> properties;
    private final ProactiveCheckRepository checks;
    private final ProactiveCheckService proactiveChecks;
    private final ProfileSeedTurns turns;
    private final UserProfileSeeding seeding;
    private final AppUserRepository users;
    private final PrimaryAgents primaryAgents;
    private final HermesConnectorClient installs;
    private final UserExecutionLimiter limiter;
    private final AgentExecutionRepository executions;
    private final DeployIntake intake;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    @Scheduled(cron = "${assistant.memory-organize.profile-seed-cron:0 */10 * * * *}")
    public void runScheduled() {
        try {
            runOnce();
        } catch (RuntimeException ex) {
            log.warn("처음 나누기 차례가 실패했다 reason={}", ex.getClass().getSimpleName(), ex);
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
        Instant dayStart = clock.instant().atZone(serviceTime.zone()).toLocalDate().atStartOfDay(serviceTime.zone()).toInstant();
        List<ProactiveCheck> recent = checks.findByTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(
            CheckTrigger.PROFILE_SEED, dayStart.minus(Duration.ofDays(1)));
        if (recent.stream().anyMatch(this::stillRunning)
            || !checks.findByTriggerAndStatusOrderByIdAsc(CheckTrigger.PROFILE_SEED, CheckStatus.RUNNING).isEmpty()) {
            return;
        }
        turns.forgetAll();
        Optional<Admission> admitted = intake.admitAuto();
        if (admitted.isEmpty()) {
            log.info("배포 중이라 처음 나누기를 풀린 뒤로 미룬다");
            return;
        }
        try (Admission admission = admitted.get()) {
            for (AppUser user : candidates) {
                if (failuresToday(user.id(), dayStart) >= MAX_ATTEMPTS) {
                    continue;
                }
                // 모델이 필요 없는 사용자는 고르면서 끝내므로 비서와 자리보다 먼저 고른다
                Optional<SeedBatch> batch = seeding.next(user.id());
                if (batch.isPresent() && start(user, batch.get())) {
                    return;
                }
            }
        }
    }


    /** 그날 실패하거나 결과 블록을 읽지 못한 실행 수다. */
    private long failuresToday(Long userId, Instant dayStart) {
        return checks.findByUserIdAndTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(userId, CheckTrigger.PROFILE_SEED, dayStart).stream()
            .filter(check -> check.status() == CheckStatus.FAILED || check.status() == CheckStatus.STOPPED
                || check.outcome() == CheckOutcome.INVALID_RESULT)
            .count();
    }


    /**
     * 묶음 하나로 실행을 연다. 열었으면 참이다. 기본 비서나 판정 plugin 이 없거나 사용자가 자리를 쥐고 있거나 열지 못하면 거짓이고, 다음 차례에 같은 묶음을 다시
     * 고른다.
     */
    private boolean start(AppUser user, SeedBatch batch) {
        CurrentUser owner = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        Optional<Agent> primary = primaryAgents.of(owner);
        if (primary.isEmpty() || !guarded(primary.get()) || limiter.used(owner.id()) > 0) {
            return false;
        }
        try {
            proactiveChecks.startMemoryJob(owner, primary.get().code(), CheckTrigger.PROFILE_SEED, check -> {
                turns.prepare(check.id(), batch);
                seeding.attempted(owner.id());
            });
            log.info("처음 나누기를 열었다 userId={} resplit={} entries={}", owner.id(), batch.resplit(), batch.entries().size());
            return true;
        } catch (ApiException ex) {
            log.info("처음 나누기를 열지 못했다 userId={} code={}", owner.id(), ex.code());
            return false;
        }
    }


    /** 줄이 돌거나, 닫혔어도 루트 실행이 아직 돈다. 그 turn 이 끝나기 전에 새 묶음을 열지 않는다. */
    private boolean stillRunning(ProactiveCheck check) {
        return check.status() == CheckStatus.RUNNING || check.rootExecutionId() != null && executions.findById(check.rootExecutionId())
            .map(execution -> execution.status() == ExecutionStatus.RUNNING)
            .orElse(false);
    }


    /** 그 profile 에 판정 plugin 이 있는가. 없거나 읽지 못하면 Hermes 내장 도구를 막을 수 없어 열지 않는다. */
    private boolean guarded(Agent agent) {
        try {
            return installs.readToolGuard(agent.hermesProfile());
        } catch (RuntimeException ex) {
            log.warn("처음 나누기의 판정 plugin 을 읽지 못했다 agentId={}", agent.id(), ex);
            return false;
        }
    }
}
