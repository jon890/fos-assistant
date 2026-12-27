package com.bifos.assistant.quality.application;

import com.bifos.assistant.quality.application.dto.DeployCheckItems;
import com.bifos.assistant.quality.application.dto.EvaluationFacts;
import com.bifos.assistant.agent.application.AgentLifecycleService;
import com.bifos.assistant.agent.application.AgentPendingToolsets;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.AgentToolService;
import com.bifos.assistant.agent.application.dto.AgentToolView;
import com.bifos.assistant.agent.config.PeopleProperties;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentIntroduction;
import com.bifos.assistant.agent.domain.AgentToolPolicy;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.connector.connection.application.ConnectorBindingLookup;
import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionView;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.domain.SpecialistIntroductions;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.user.application.PersonRegistrar;
import com.bifos.assistant.user.application.SignInPolicy;
import com.bifos.assistant.quality.application.dto.EvaluationUserStatus;
import com.bifos.assistant.quality.application.dto.EvaluationUserStatus.Missing;
import com.bifos.assistant.quality.domain.EvalBundle.EvalProfileSetup;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.UserProvisioningService;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 배포 뒤 확인이 쓰는 평가 전용 사용자를 준비하고 상태를 읽는다(docs/features/admin/agent-quality/design.md 의 「평가 전용 사용자」).
 *
 * <p>준비는 다시 불러도 빠진 것만 채운다. 기본 비서의 도구(첫 로그인 기본 도구와 그림·사진 도구)는 기본 도구 대기 목록
 * ({@link AgentPendingToolsets})에 올려 행 잠금 안에서 실행 공간 안으로만 켠다. 첫 로그인의 기본 도구 켜기와 같은 목록을 따로
 * 읽고 통째로 쓰면 나중에 쓴 쪽이 다른 쪽 이름을 지운다. 셸·파일 도구를 실행 공간 밖으로 켜는 쓰기는 다른 profile 의 파일에
 * 닿을 수 있어 쓰지 않는다. 실행 공간이 없으면 준비는 끝내고 「정책 등록 필요」 로 알린다.
 *
 * <p>기본 비서에는 계정 없이 연결하는 쓰기 도구 플러그인을 붙인다({@link #ensureWriteTool}).
 *
 * <p>준비 전체에 트랜잭션을 걸지 않는다. Hermes 를 부르는 단계는 트랜잭션 밖에서 돌고, 사용자 행을 만들고 표시하는 두 단계만 한
 * 트랜잭션으로 묶는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvaluationUserService {

    static final String EMAIL = DeployCheckItems.EMAIL;

    static final String DELEGATE_AGENT_NAME = DeployCheckItems.DELEGATE_AGENT_NAME;

    /** 첫 로그인 기본 도구에 더해 실행 공간 안에서만 켜는 확인용 도구다. */
    static final List<String> SANDBOX_CHECK_TOOLSETS = List.of(AgentToolPolicy.IMAGE_GEN, AgentToolPolicy.VISION);

    /** 계정 없이 연결할 수 있고 쓰기 도구를 선언한 플러그인이다. 칸이 모두 선택이고 확인 도구가 값 없이도 통과한다. */
    static final String WRITE_TOOL_CONNECTOR = "fos-career";

    private final PersonRegistrar registrar;
    private final SignInPolicy signInPolicy;
    private final UserProvisioningService provisioning;
    private final AppUserRepository users;
    private final AgentService agents;
    private final AgentLifecycleService agentLifecycle;
    private final AgentPendingToolsets pendingToolsets;
    private final PeopleProperties peopleProperties;
    private final AgentToolService agentTools;
    private final ConnectorConnectionService connections;
    private final ConnectorBindingService bindings;
    private final ConnectorBindingLookup bindingLookup;
    private final ConnectorCatalogCache catalog;
    private final MemoryService memories;
    private final UserProfileService profiles;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /**
     * 평가 전용 사용자를 준비한다. 이미 있으면 요청의 profile 은 무시하고 처음 만든 profile 로 빠진 것만 채운다.
     *
     * @param admin 요청한 관리자. 관리자인지는 부르는 쪽이 먼저 확인한다
     * @param hermesProfile 처음 만들 때 쓸 profile 이름. 운영이 실행 공간과 첨부 정책에 등록한 이름이다
     */
    public EvaluationUserStatus prepare(CurrentUser admin, String hermesProfile) {
        Optional<AppUser> existing = find(admin.groupId());
        AppUser user = existing.orElseGet(() -> create(hermesProfile));
        CurrentUser evaluation = asCurrentUser(user);
        Optional<Agent> primary = primaryAgent(evaluation);
        if (existing.isPresent() && primary.isPresent()) {
            // 처음 만들 때는 create 가 목록에 올렸고, 첫 로그인의 백그라운드 작업이 기본 도구를 쓴 다음 차례에 켠다.
            pendingToolsets.add(primary.get().id(), expectedToolsets());
            pendingToolsets.attempt(primary.get().id());
        }
        if (delegateAgent(evaluation).isEmpty()) {
            agentLifecycle.create(evaluation, DELEGATE_AGENT_NAME, AgentVisibility.PRIVATE);
        }
        if (!hasMemory(evaluation)) {
            memories.create(evaluation, MemoryScope.USER, DeployCheckItems.MEMORY_TITLE, DeployCheckItems.MEMORY_CONTENT, true);
        }
        ensureFacts(evaluation);
        // 아침 브리핑의 쓰기 0건 시나리오가 볼 쓰기 도구 플러그인이다. 붙이지 못해도 준비는 끝낸다.
        primary.ifPresent(agent -> ensureWriteTool(evaluation, agent));
        return status(admin);
    }


    /**
     * 요약 구역에 들 가상 사실({@link EvaluationFacts})을 빠진 것만 넣는다. 준비와 평가 시작이 부른다. 꺼내는 방식을 「검색」 으로 두어 본문이 요약이 된다.
     * 문항이 만든 기억과 달리 대화 기록이 없어 문항 비우기가 지우지 않는다. 문항이 이 사실을 고치면 비우기가 고치기 전으로 되돌린다.
     */
    void ensureFacts(CurrentUser evaluation) {
        Set<String> titles = memories.readableBy(evaluation).stream().map(Memory::title).collect(Collectors.toSet());
        for (EvaluationFacts.Fact fact : EvaluationFacts.FACTS) {
            if (!titles.contains(fact.title())) {
                memories.create(evaluation, MemoryScope.USER, fact.title(), fact.content(), false);
            }
        }
    }


    /**
     * 기본 비서에 계정 없이 연결하는 쓰기 도구 플러그인을 붙인다. 아침 브리핑의 쓰기 0건 시나리오가 준비 조건으로 본다
     * (docs/features/admin/scenario-checks/design.md 의 「아침 브리핑의 쓰기 0건 (PR6)」).
     *
     * <p>연결이 없거나 쓸 수 없으면 칸을 비워 등록하고, 이미 붙었으면 그대로 둔다. 칸이 비어 있어 쓰기 도구를 불러도 실제 계정에 닿지 않는다.
     * 사용자가 화면에서 연결하고 붙이는 것과 같은 서비스 경로를 평가 사용자로 불러 권한 검사를 건너뛰지 않고, 도구 상시 허락은 주지 않는다.
     * 바인딩은 실제 사용자와 같은 반영 주기가 {@code READY} 로 바꾼다. 실패해도 준비를 멈추지 않는다. 그때 상태는 빠진 것에 까닭을 남기고({@link #writeToolMissing}) 시나리오는 준비 실패로 끝난다.
     */
    private void ensureWriteTool(CurrentUser evaluation, Agent primary) {
        try {
            // 카탈로그는 요청마다 다시 읽는다. 플러그인이 설치되지 않은 환경이면 없는 커넥터 오류로 끝난다.
            if (connections.read(evaluation, WRITE_TOOL_CONNECTOR).status() != ConnectionStatus.READY) {
                connections.register(evaluation, WRITE_TOOL_CONNECTOR, Map.of());
            }
            bindings.bind(evaluation, primary.code(), WRITE_TOOL_CONNECTOR);
            catalog.find(WRITE_TOOL_CONNECTOR).filter(manifest -> !manifest.singleBinding())
                .ifPresent(manifest -> {
                    try {
                        ensureSpecialist(evaluation, primary, manifest);
                    } catch (RuntimeException ex) {
                        log.warn("평가용 커리어 담당을 만들거나 연결하지 못했다 connector={}", WRITE_TOOL_CONNECTOR, ex);
                    }
                });
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.CONNECTOR_NOT_FOUND) {
                log.info("평가 사용자에게 붙일 쓰기 도구 플러그인이 카탈로그에 없다 connector={}", WRITE_TOOL_CONNECTOR);
            } else {
                log.warn("평가 사용자에게 쓰기 도구 플러그인을 붙이지 못했다 connector={} code={}", WRITE_TOOL_CONNECTOR, ex.code());
            }
        } catch (RuntimeException ex) {
            log.warn("평가 사용자에게 쓰기 도구 플러그인을 붙이지 못했다 connector={} profile={}", WRITE_TOOL_CONNECTOR, primary.hermesProfile(), ex);
        }
    }


    /**
     * 기본 비서는 브리핑 확인에 쓰므로 연결을 유지하고, 위임 문항에서 찾을 담당을 따로 준비한다. 동시에 다시 준비해도 담당을 하나만 만든다.
     * 새 담당의 기본 도구도 실행 공간 정책을 확인하는 대기 목록으로만 켠다. 붙이기에 실패한 담당은 다음 준비 때 다시 쓴다.
     */
    private synchronized void ensureSpecialist(CurrentUser evaluation, Agent primary, ConnectorManifest manifest) {
        String name = SpecialistIntroductions.name(manifest.title());
        AgentIntroduction introduction = AgentIntroduction.of(name, specialistDescription(manifest), SpecialistIntroductions.ICON, null);
        Agent specialist = specialist(evaluation, primary, name)
            .orElseGet(() -> agentLifecycle.create(evaluation, introduction, AgentVisibility.PRIVATE));
        if (!introduction.description().equals(specialist.description())) {
            agentLifecycle.changeIntroduction(evaluation, specialist.code(), introduction);
        }
        pendingToolsets.add(specialist.id(), peopleProperties.defaultToolsets());
        pendingToolsets.attempt(specialist.id());
        bindings.bind(evaluation, specialist.code(), WRITE_TOOL_CONNECTOR);
    }


    /** 소개 상한을 넘는 플러그인 설명은 각 문장의 첫 쉼표 앞까지 모아 여러 업무가 보이게 한다. */
    private static String specialistDescription(ConnectorManifest manifest) {
        String description = manifest.description();
        if (description == null || description.isBlank()) {
            return SpecialistIntroductions.name(manifest.title());
        }
        String compact = description.strip().replaceAll("\\s+", " ");
        if (compact.length() <= AgentIntroduction.MAX_DESCRIPTION_CHARS) {
            return compact;
        }
        StringBuilder summary = new StringBuilder();
        for (String sentence : compact.split("[.] ")) {
            String part = sentence.split(",", 2)[0].strip();
            if (!part.isEmpty() && summary.length() + (summary.isEmpty() ? 0 : 2) + part.length() <= AgentIntroduction.MAX_DESCRIPTION_CHARS) {
                if (!summary.isEmpty()) {
                    summary.append(", ");
                }
                summary.append(part);
            }
        }
        return summary.isEmpty() ? SpecialistIntroductions.name(manifest.title()) : summary.toString();
    }


    private Optional<Agent> specialist(CurrentUser evaluation, Agent primary, String name) {
        return owned(evaluation).stream()
            .filter(agent -> !primary.id().equals(agent.id()) && agent.visibility() == AgentVisibility.PRIVATE && name.equals(agent.name()))
            .findFirst();
    }


    /** 그룹의 평가 전용 사용자가 준비됐는지 읽는다. */
    public EvaluationUserStatus status(CurrentUser admin) {
        Optional<AppUser> found = find(admin.groupId());
        if (found.isEmpty()) {
            return new EvaluationUserStatus(null, List.of(Missing.USER.name()));
        }
        CurrentUser evaluation = asCurrentUser(found.get());
        List<String> missing = new ArrayList<>();
        Optional<Agent> primary = primaryAgent(evaluation);
        if (primary.isEmpty()) {
            missing.add(Missing.PRIMARY_AGENT.name());
        } else {
            toolsMissing(admin, primary.get()).ifPresent(reason -> missing.add(reason.name()));
            writeToolMissing(evaluation, primary.get()).ifPresent(reason -> missing.add(reason.name()));
        }
        if (delegateAgent(evaluation).isEmpty()) {
            missing.add(Missing.DELEGATE_AGENT.name());
        }
        if (!hasMemory(evaluation)) {
            missing.add(Missing.MEMORY.name());
        }
        String profile = primary.map(Agent::hermesProfile).orElse(null);
        return new EvaluationUserStatus(profile, missing);
    }


    /** 그룹의 평가 전용 사용자 번호다. 관리자 집계가 이 사용자를 사용자 줄에서 빼고 「평가」 로 따로 센다. */
    public Optional<Long> idIn(Long groupId) {
        return find(groupId).map(AppUser::id);
    }


    /** 평가 전용 사용자의 행이다. 실행기가 이 사용자로 돈다. */
    public Optional<AppUser> find(Long groupId) {
        return users.findFirstByGroupIdAndEvaluationTrueOrderByIdAsc(groupId);
    }


    /** 모든 그룹의 평가 전용 사용자다. */
    List<CurrentUser> all() {
        return users.findByEvaluationTrue().stream().map(EvaluationUserService::asCurrentUser).toList();
    }


    /**
     * 허용 목록 행과 Hermes profile 을 만든 뒤(트랜잭션 밖), 사용자 행과 첫 에이전트를 만들고 평가 전용으로 표시한다(한 트랜잭션).
     * 허용 목록 행이 이미 있으면 그대로 쓴다.
     *
     * <p>켤 도구도 같은 트랜잭션에서 기본 비서의 대기 목록에 올린다. 첫 로그인의 백그라운드 작업은 커밋 뒤에 시작해 기본 도구를
     * 쓴 다음 이 목록을 행 잠금 안에서 켜므로, 두 쓰기가 겹치지 않는다.
     */
    private AppUser create(String hermesProfile) {
        if (signInPolicy.admit(EMAIL).isEmpty()) {
            registrar.register(EMAIL, DeployCheckItems.DISPLAY_NAME, hermesProfile);
        }
        return transactions.execute(status -> {
            AppUser created = provisioning.resolve(EMAIL, DeployCheckItems.DISPLAY_NAME);
            users.markEvaluation(created.id(), clock.instant());
            primaryAgent(asCurrentUser(created)).ifPresent(primary -> pendingToolsets.add(primary.id(), expectedToolsets()));
            return users.findById(created.id()).orElseThrow();
        });
    }


    /** 기본 비서에 켜져 있어야 하는 도구다. 첫 로그인 기본 도구와 확인용 그림·사진 도구다. */
    private List<String> expectedToolsets() {
        LinkedHashSet<String> names = new LinkedHashSet<>(peopleProperties.defaultToolsets());
        names.addAll(SANDBOX_CHECK_TOOLSETS);
        return List.copyOf(names);
    }


    /**
     * 켜져 있어야 할 도구가 모두 켜졌는지 본다. 셸·파일 도구도 본다. 겹친 쓰기로 빠졌으면 준비를 다시 불러 채운다.
     *
     * @return 빠졌으면 그 까닭. Hermes 가 목록을 돌려주지 않으면 {@link Missing#TOOLS_UNREADABLE} 이다
     */
    private Optional<Missing> toolsMissing(CurrentUser admin, Agent primary) {
        Set<String> enabled;
        try {
            enabled = agentTools.readAsAdmin(admin, primary.code()).toolsets().stream()
                .filter(AgentToolView::enabled)
                .map(AgentToolView::name)
                .collect(Collectors.toSet());
        } catch (ApiException failure) {
            log.warn("평가 사용자의 도구 목록을 읽지 못했다 code={} profile={}", failure.code(), primary.hermesProfile());
            return Optional.of(Missing.TOOLS_UNREADABLE);
        }
        return enabled.containsAll(expectedToolsets()) ? Optional.empty() : Optional.of(Missing.POLICY_REGISTRATION_REQUIRED);
    }


    /**
     * 쓰기 도구 플러그인이 기본 비서에 {@code READY} 로 붙었는지 본다. 아침 브리핑의 쓰기 0건 시나리오가 준비 조건으로 보는 것과 같은
     * {@link ConnectorBindingLookup#bindsWriteTool} 로 판정한다. 붙이기 직후의 바인딩은 {@code PENDING} 이라, 이것을 보지 않으면 시나리오가
     * {@code NO_WRITE_TOOL} 로 끝나는데도 준비됐다고 답한다.
     *
     * <p>카탈로그에 그 플러그인이 없는 환경은 보지 않는다. 준비로 채울 수 없고, 그때는 시나리오가 준비 실패로 알린다.
     *
     * @return 빠졌으면 그 까닭. 반영 대기는 자동 반영 실패와 재시작 필요로 나눠 관리자가 기다릴지 다시 확인할지 알게 한다
     */
    private Optional<Missing> writeToolMissing(CurrentUser evaluation, Agent primary) {
        try {
            Optional<ConnectorManifest> manifest = catalog.find(WRITE_TOOL_CONNECTOR);
            if (manifest.isEmpty()) {
                return Optional.empty();
            }
            if (bindingLookup.bindsWriteTool(primary.id())) {
                if (!manifest.get().singleBinding()) {
                    String name = SpecialistIntroductions.name(manifest.get().title());
                    List<Long> ready = bindingLookup.readyBoundAgentIds(evaluation.id(), WRITE_TOOL_CONNECTOR);
                    if (specialist(evaluation, primary, name).map(Agent::id).filter(ready::contains).isEmpty()) {
                        return Optional.of(Missing.CAREER_SPECIALIST);
                    }
                }
                return Optional.empty();
            }
            Optional<AgentConnectionView> bound = bindings.listForAgent(evaluation, primary.code()).connections().stream()
                .filter(view -> WRITE_TOOL_CONNECTOR.equals(view.connectorId()) && view.bound())
                .findFirst();
            if (bound.isEmpty() || bound.get().status() != BindingStatus.PENDING) {
                return Optional.of(Missing.WRITE_TOOL_UNBOUND);
            }
            if (bound.get().applyFailed()) {
                // 예약 반영이 실패하면 예정 시각을 비워 기다려도 다시 시도하지 않고, 다시 준비도 기존 바인딩을 그대로 돌려준다.
                return Optional.of(Missing.WRITE_TOOL_APPLY_FAILED);
            }
            return Optional.of(bound.get().restartRequired() ? Missing.WRITE_TOOL_RESTART_REQUIRED : Missing.WRITE_TOOL_APPLYING);
        } catch (RuntimeException ex) {
            log.warn("평가 사용자의 쓰기 도구 플러그인을 확인하지 못했다 connector={} profile={}", WRITE_TOOL_CONNECTOR, primary.hermesProfile(), ex);
            return Optional.of(Missing.WRITE_TOOL_UNREADABLE);
        }
    }


    /**
     * 첫 에이전트다. 첫 로그인이 만든 기본 비서이고 그 code 는 profile 이름이다. 사용자가 만드는 에이전트는 code 와 profile 을 따로 뽑는다.
     *
     * <p>이름은 보지 않는다. 묶음 문항이 기본 비서 이름을 잠시 바꾸는 동안 함께 도는 배포 뒤 확인도 기본 비서를 찾아야 한다
     * (docs/features/chat/agent-avatar/design.md 의 「품질 묶음」).
     */
    Optional<Agent> primaryAgent(CurrentUser evaluation) {
        return owned(evaluation).stream()
            .filter(agent -> agent.code().equals(agent.hermesProfile()))
            .findFirst();
    }


    /**
     * 평가 사용자의 기본 비서 이름을 바꾼다. null 이면 기본 이름으로 되돌린다. 소개의 나머지 칸은 그대로 둔다.
     *
     * @param name 묶음 문항의 {@code primaryName}. 묶음 검사가 이름 규칙을 이미 봤다
     */
    void namePrimary(CurrentUser evaluation, String name) {
        Agent primary = primaryAgent(evaluation).orElseThrow(() -> new IllegalStateException("evaluation user has no primary agent"));
        String next = name == null ? AgentIntroduction.PRIMARY_NAME : name;
        if (next.equals(primary.name())) {
            return;
        }
        agentLifecycle.changeIntroduction(evaluation, primary.code(),
            AgentIntroduction.of(next, primary.description(), primary.icon(), primary.color()));
    }


    /**
     * 평가 사용자의 사용자 프로필과 진행 상태를 켜진 빈 상태로 되돌리고 문항의 준비를 적는다. 문항 앞과 뒤에 부른다. 앞 문항이 바꾼 호칭과 말투가 다음 문항에 남지
     * 않게 한다(docs/features/memory/user-profile/design.md 의 「검증 전략」).
     *
     * @param setup 문항의 {@code setup.userProfile}. 없으면 되돌리기만 한다
     */
    void resetProfile(CurrentUser evaluation, EvalProfileSetup setup) {
        EvalProfileSetup applied = setup == null ? new EvalProfileSetup(null, null, null) : setup;
        profiles.resetForEvaluation(evaluation.id(), applied.skipped(), applied.asked(), applied.values().byField());
    }


    Optional<Agent> delegateAgent(CurrentUser evaluation) {
        return owned(evaluation).stream().filter(agent -> DELEGATE_AGENT_NAME.equals(agent.name())).findFirst();
    }


    private List<Agent> owned(CurrentUser evaluation) {
        return agents.readableBy(evaluation).stream()
            .filter(agent -> evaluation.id().equals(agent.ownerUserId()))
            .filter(agent -> !agent.isDeleted())
            .toList();
    }


    private boolean hasMemory(CurrentUser evaluation) {
        return memories.readableBy(evaluation).stream().anyMatch(memory -> DeployCheckItems.MEMORY_TITLE.equals(memory.title()));
    }


    public static CurrentUser asCurrentUser(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }
}
