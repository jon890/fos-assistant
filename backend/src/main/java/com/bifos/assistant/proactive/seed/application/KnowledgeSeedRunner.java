package com.bifos.assistant.proactive.seed.application;

import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.nextturn.application.RoomNotices;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.proactive.seed.domain.KnowledgeSeed;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.seed.domain.type.KnowledgeSeedState;
import com.bifos.assistant.proactive.seed.infra.KnowledgeSeedRepository;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.UserExecutionLimiter;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 개인 지식 처음 채우기 작업이다(ADR-20261203 / personal-knowledge). 규칙은 {@code docs/features/proactive/personal-knowledge/design.md} 의
 * 「처음 채우기(PR1)」 가 갖는다.
 *
 * <p>배포 마이그레이션이 넣은 {@code knowledge_seed} 줄을 한 번에 하나씩 돌린다. 한 차례는 먼저 도는 줄의 살펴보기가 끝났는지 보고 끝났으면 결과를 적는다.
 * 도는 줄이 없을 때만 기다리는 줄 하나를 골라 그 사용자의 기본 비서로 살펴보기 계기 {@code KNOWLEDGE_SEED} 를 연다. 끝남을 사건이 아니라 다음
 * 차례에서 보므로, 서버가 다시 떠 기동 정리가 닫은 살펴보기도 같은 길로 정리된다. 줄이 닫혀도 루트 실행이 아직 돌면 끝나기를 기다린다.
 *
 * <ul>
 * <li>기본 비서가 없거나 꺼졌거나 지워졌으면 {@code SKIPPED} 다
 * <li>그 profile 에 판정 plugin 이 없으면 위험한 도구를 막을 수 없어 열지 않는다. 한 시간마다 한 번 시도로 세고 세 번째에 {@code SKIPPED} 로 끝낸다
 * <li>그 사용자가 자리를 쥐고 있으면(대화 turn, 예약 실행 등) 이번 차례에 건너뛰고 다음 사용자를 본다
 * <li>살펴보기가 성공했거나 지식 제안을 하나라도 만들었으면 {@code DONE} 이다. 제안이 있으면 기본 대화에 알림 줄 하나를 남긴다
 * <li>그 밖에는 시도 수를 올려 {@code PENDING} 으로 돌리고 {@link #MAX_ATTEMPTS} 번째에 {@code FAILED} 로 끝낸다
 * </ul>
 *
 * <p>상태는 조건부 갱신으로만 바꾼다. 다른 차례가 먼저 바꿨으면 이 차례는 아무것도 하지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KnowledgeSeedRunner {

    /** 한 사용자의 시도 상한이다. 이 수만큼 실패하면 {@code FAILED} 다. */
    static final int MAX_ATTEMPTS = 3;
    /** 판정 plugin 이 없는 사용자를 다시 보는 간격이다. 이 간격마다 한 번 시도로 센다. */
    static final Duration UNGUARDED_RETRY = Duration.ofHours(1);
    /** 한 차례에 살펴보는 기다리는 줄의 수다. 앞 사용자가 바쁘면 다음 사용자를 본다. */
    static final int PENDING_PAGE = 20;
    /** 알림 줄 끝의 링크다. 웹의 알림 줄이 이 끝맺음을 단추로 그린다. */
    static final String REVIEW_LINK = " [검토할 기억 열기](/memory)";

    private final KnowledgeSeedRepository seeds;
    private final ProactiveCheckRepository checks;
    private final AppUserRepository users;
    private final PrimaryAgents primaryAgents;
    private final HermesConnectorClient installs;
    private final ProactiveCheckService proactiveChecks;
    private final UserExecutionLimiter limiter;
    private final KnowledgeDocuments knowledge;
    private final AgentExecutionRepository executions;
    private final RoomNotices roomNotices;
    private final DeployIntake intake;
    private final TransactionTemplate transactions;
    private final Clock clock;

    private final AtomicBoolean running = new AtomicBoolean();


    @Scheduled(cron = "${assistant.knowledge-seed.run-cron}")
    public void runScheduled() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            runOnce();
        } catch (RuntimeException ex) {
            log.warn("처음 채우기 차례가 실패했다", ex);
        } finally {
            running.set(false);
        }
    }


    /** 한 차례다. 도는 줄을 정리하고, 도는 줄이 남지 않았으면 기다리는 줄 하나를 연다. */
    public void runOnce() {
        boolean stillRunning = false;
        for (KnowledgeSeed seed : seeds.findByStateOrderByUserIdAsc(KnowledgeSeedState.RUNNING, PageRequest.of(0, PENDING_PAGE))) {
            stillRunning |= settle(seed);
        }
        if (stillRunning) {
            return;
        }
        Optional<Admission> admitted = intake.admitAuto();
        if (admitted.isEmpty()) {
            log.info("배포 중이라 처음 채우기를 풀린 뒤로 미룬다");
            return;
        }
        try (Admission admission = admitted.get()) {
            List<KnowledgeSeed> pending = seeds.findByStateOrderByUserIdAsc(KnowledgeSeedState.PENDING, PageRequest.of(0, PENDING_PAGE));
            for (KnowledgeSeed seed : pending) {
                if (start(seed)) {
                    return;
                }
            }
        }
    }


    /** 도는 줄의 살펴보기가 끝났으면 결과를 적는다. 아직 돌면 참이다. */
    private boolean settle(KnowledgeSeed seed) {
        Optional<ProactiveCheck> found = seed.proactiveCheckId() == null ? Optional.empty() : checks.findById(seed.proactiveCheckId());
        if (found.isPresent() && (found.get().status() == CheckStatus.RUNNING || rootRunning(found.get()))) {
            return true;
        }
        long proposals = found.map(this::proposalsOf).orElse(0L);
        boolean succeeded = found.isPresent() && found.get().status() == CheckStatus.SUCCEEDED;
        if (succeeded || proposals > 0) {
            // 한 번이라도 제안을 만들었으면 실패여도 끝낸다. 다시 돌면 같은 제안이 두 번 생긴다
            if (moved(seed, KnowledgeSeedState.RUNNING, KnowledgeSeedState.DONE) && proposals > 0) {
                roomNotices.post(seed.userId(), "검토할 지식 제안 " + proposals + "개가 있어요" + REVIEW_LINK);
            }
            log.info("처음 채우기를 끝냈다 userId={} proposals={}", seed.userId(), proposals);
            return false;
        }
        transactions.executeWithoutResult(status -> seeds.failAttempt(seed.userId(), MAX_ATTEMPTS, clock.instant()));
        log.info("처음 채우기 시도가 실패했다 userId={} attempts={}", seed.userId(), seed.attempts() + 1);
        return false;
    }


    /**
     * 살펴보기 줄은 닫혔지만 루트 실행이 아직 도는가. 서버가 다시 뜨면 기동 정리가 줄만 닫고 다시 붙은 turn 은 상한까지 돈다. 그 turn 이 끝나기 전에
     * 판정하면 제안을 놓치고 다시 열어 제안이 두 번 생긴다.
     */
    private boolean rootRunning(ProactiveCheck check) {
        return check.rootExecutionId() != null && executions.findById(check.rootExecutionId())
            .map(execution -> execution.status() == ExecutionStatus.RUNNING)
            .orElse(false);
    }


    /** 그 살펴보기 트리가 만든 지식 제안 수다. 세지 못하면 0 으로 보고 알림 줄을 남기지 않는다. 제안은 기억 화면에 남는다. */
    private long proposalsOf(ProactiveCheck check) {
        if (check.rootExecutionId() == null) {
            return 0;
        }
        try {
            return knowledge.countProposals(check.userId(), executions.findIdsInTree(check.rootExecutionId()));
        } catch (RuntimeException ex) {
            log.warn("처음 채우기의 지식 제안을 세지 못했다 checkId={}", check.id(), ex);
            return 0;
        }
    }


    /** 기다리는 줄 하나를 연다. 열었으면 참이다. 건너뛰었거나 돌리지 않기로 했으면 거짓이다. */
    private boolean start(KnowledgeSeed seed) {
        Optional<AppUser> user = users.findById(seed.userId());
        if (user.isEmpty()) {
            return false;
        }
        CurrentUser owner = new CurrentUser(user.get().id(), user.get().email(), user.get().displayName(), user.get().groupId(), user.get().role());
        Optional<Agent> primary = primaryAgents.of(owner);
        if (primary.isEmpty()) {
            skip(seed, "기본 비서가 없다");
            return false;
        }
        Boolean guarded = guarded(primary.get());
        if (guarded == null) {
            return false;
        }
        if (!guarded) {
            deferUnguarded(seed);
            return false;
        }
        if (limiter.used(owner.id()) > 0) {
            return false;
        }
        try {
            proactiveChecks.startKnowledgeSeed(owner, primary.get().code(), check -> {
                if (seeds.markRunning(owner.id(), check.id(), clock.instant()) != 1) {
                    throw new IllegalStateException("knowledge seed row is no longer pending");
                }
            });
            log.info("처음 채우기를 열었다 userId={}", owner.id());
            return true;
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.AGENT_DISABLED || ex.code() == ErrorCode.AGENT_NOT_FOUND) {
                skip(seed, "기본 비서를 쓸 수 없다");
            }
            // 바쁨과 살펴보기를 꺼 둔 설정은 다음 차례에 다시 본다
            return false;
        } catch (IllegalStateException ex) {
            log.info("다른 차례가 먼저 처음 채우기 줄을 바꿨다 userId={}", owner.id());
            return false;
        }
    }


    /** 지금 상태가 {@code from} 일 때만 바꾼다. 바꿨으면 참이다. */
    private boolean moved(KnowledgeSeed seed, KnowledgeSeedState from, KnowledgeSeedState to) {
        Integer changed = transactions.execute(status -> seeds.move(seed.userId(), from, to, clock.instant()));
        return changed != null && changed == 1;
    }


    /**
     * 판정 plugin 이 없으면 열지 않고 기다린다. 설치가 잠깐 늦은 것일 수 있어 바로 끝내지 않는다. {@link #UNGUARDED_RETRY} 마다 한 번 시도로 세고
     * {@link #MAX_ATTEMPTS} 번째에 {@code SKIPPED} 로 끝내 끝없이 기다리지 않는다.
     */
    private void deferUnguarded(KnowledgeSeed seed) {
        if (seed.attempts() > 0 && seed.updatedAt().plus(UNGUARDED_RETRY).isAfter(clock.instant())) {
            return;
        }
        transactions.executeWithoutResult(status -> seeds.deferUnguarded(seed.userId(), MAX_ATTEMPTS, clock.instant()));
        log.info("기본 비서의 profile 에 판정 plugin 이 없어 처음 채우기를 미룬다 userId={} attempts={}", seed.userId(), seed.attempts() + 1);
    }


    private void skip(KnowledgeSeed seed, String reason) {
        moved(seed, KnowledgeSeedState.PENDING, KnowledgeSeedState.SKIPPED);
        log.info("처음 채우기를 돌리지 않는다 userId={} reason={}", seed.userId(), reason);
    }


    /** 그 에이전트의 profile 에 판정 plugin 이 있는가. 읽지 못하면 null 이고 다음 차례에 다시 본다. */
    private Boolean guarded(Agent agent) {
        try {
            return installs.readToolGuard(agent.hermesProfile());
        } catch (RuntimeException ex) {
            log.warn("처음 채우기의 판정 plugin 을 읽지 못했다 agentId={}", agent.id(), ex);
            return null;
        }
    }
}
