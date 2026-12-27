package com.bifos.assistant.testsupport;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.pricing.domain.ExecutionCost;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.subagent.infra.repository.SubagentUsageJobRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 브라우저 검사에서 사용량 화면의 종료 상태를 준비한다. */
@RestController
@RequestMapping("/api/v1/test-support/usage")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "assistant.test-support.enabled", havingValue = "true")
public class UsageTestSupportController {

    /** 한 번에 지우는 줄 수의 상한이다. 검사가 쌓는 양보다 넘친다. */
    private static final int CLEARED_AT_ONCE = 1_000;

    /**
     * 심을 실행에 provider 와 모델이 비었을 때 채우는 값이다.
     *
     * <p>에이전트는 모델을 갖지 않는다. 가짜 Hermes 의 기본 런타임과 같은 값이라 대화를 돌려 만든 실행과
     * 같은 줄로 묶인다.
     */
    private static final String DEFAULT_PROVIDER = "openai-codex";

    private static final String DEFAULT_MODEL = "example-model";

    private final AgentExecutionRepository executions;
    private final SubagentUsageJobRepository jobs;
    private final ProactiveCheckRepository proactiveChecks;
    private final AgentRepository agents;
    private final AppUserRepository users;
    private final CurrentUserProvider currentUser;


    /** 브라우저 검사의 관리자 화면을 다른 검사 사용자와 분리해 준비한다. */
    @PostMapping("/admin-user")
    public SeededAdminUser seedAdminUser(@RequestBody SeededAdminUser requested) {
        var caller = currentUser.requireAdmin();
        if (users.findByEmail(requested.email()).isPresent()) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "test admin user already exists");
        }
        Long groupId = requested.groupId() == null ? caller.groupId() : requested.groupId();
        users.save(AppUser.of(requested.email(), requested.displayName(), groupId, UserRole.ADMIN));
        return requested;
    }


    /**
     * 끝난 실행을 여러 건 심는다.
     *
     * <p>축이 둘 이상으로 갈리는 화면을 만들려면 에이전트와 지문과 시작 시각이 서로 다른 실행이
     * 필요한데, 대화를 돌려서는 그런 실행을 만들 수 없다. 심는 실행은 부르는 사람의 것이 된다.
     */
    @PostMapping("/executions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void seedExecutions(@RequestBody List<SeededExecution> seeds) {
        Long userId = currentUser.require().id();
        for (SeededExecution seed : seeds) {
            Agent agent = agents.findByCode(seed.agentCode()).orElseThrow();
            executions.save(AgentExecution.builder()
                .userId(userId)
                .conversationId(1L)
                .agentId(agent.id())
                .profileName(agent.hermesProfile())
                .provider(seed.provider() == null ? DEFAULT_PROVIDER : seed.provider())
                .model(seed.model() == null ? DEFAULT_MODEL : seed.model())
                .costMode(agent.costMode())
                .status(seed.status() == null ? ExecutionStatus.SUCCEEDED : seed.status())
                .errorCode(seed.errorCode())
                .timing(seed.startedAt(), seed.startedAt().plusMillis(1_200L))
                .tokens(seed.inputTokens(), null, seed.outputTokens(), seed.inputTokens() + seed.outputTokens())
                .cost(new ExecutionCost(seed.estimatedCostMicros(), seed.actualCostMicros(), "USD", "test-support"))
                .contextChars(seed.contextChars())
                .runtimeFingerprint(seed.runtimeFingerprint())
                .build());
        }
    }


    /**
     * 부르는 사람의 실행 기록과 그 실행의 하위 에이전트 재조회 작업 줄을 지운다. 검사가 심은 것만 남기려면 먼저 비워야 한다.
     *
     * <p>작업 줄을 남기면 부모 실행이 없어 재조회가 그 줄의 상태를 바꾸지 못한다. 다음 시도 시각이 굳은 채
     * {@code WAITING} 으로 남아 재조회 차례의 앞을 차지하고, 뒤에 생긴 작업이 한 주기 안에 돌지 못한다.
     *
     * <p>먼저 살펴보기 줄({@code proactive_check})도 루트 실행을 외래 키로 가리키므로 실행보다 먼저 지운다. 남기면 실행을 지우는
     * 문장이 외래 키에 걸려 실패한다. 그 살펴보기의 발견 줄은 마이그레이션의 {@code ON DELETE CASCADE} 로 함께 지워진다.
     */
    @DeleteMapping("/executions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clearExecutions() {
        List<AgentExecution> cleared = executions.findByUserIdOrderByIdDesc(currentUser.require().id(), PageRequest.of(0, CLEARED_AT_ONCE));
        List<Long> ids = cleared.stream().map(AgentExecution::id).toList();
        jobs.deleteAll(jobs.findByExecutionIdIn(ids));
        ids.forEach(id -> proactiveChecks.findByRootExecutionId(id).ifPresent(proactiveChecks::delete));
        executions.deleteAll(cleared);
    }


    /**
     * 심을 실행 하나의 값이다.
     *
     * @param provider 비우면 {@link #DEFAULT_PROVIDER} 를 쓴다
     * @param model 비우면 {@link #DEFAULT_MODEL} 을 쓴다
     * @param runtimeFingerprint 비우면 지문 없이 심는다
     * @param actualCostMicros 비우면 구독 경로처럼 실제 청구액이 없는 실행이 된다
     * @param status 비우면 성공한 실행이다
     * @param errorCode 비우면 오류 코드가 없다
     */
    public record SeededExecution(
        String agentCode,
        String provider,
        String model,
        String runtimeFingerprint,
        Instant startedAt,
        Long inputTokens,
        Long outputTokens,
        Long contextChars,
        Long estimatedCostMicros,
        Long actualCostMicros,
        ExecutionStatus status,
        String errorCode) {
    }

    /**
     * 관리자 권한으로 따로 심을 브라우저 검사 사용자다.
     *
     * @param groupId 비우면 부른 사람의 그룹이다. 그룹 전체를 세는 화면을 다른 검사의 실행과 섞지 않으려면 새 번호를 준다
     */
    public record SeededAdminUser(String email, String displayName, Long groupId) {
    }


    /** 가장 최근 실행을 고아 실행으로 표시한다. */
    @PostMapping("/last-execution/orphaned")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void orphanLastExecution() {
        AgentExecution execution = executions.findAll(PageRequest.of(0, 1, Sort.by(Sort.Direction.DESC, "id"))).stream()
            .findFirst()
            .orElseThrow();
        execution.markFailed("ORPHANED", Instant.now());
        executions.save(execution);
    }
}
