package com.bifos.assistant.quality.application;

import com.bifos.assistant.quality.application.dto.DeployCheckItems;
import com.bifos.assistant.quality.application.dto.EvaluationFacts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.application.ConnectorBindingApplier;
import com.bifos.assistant.connector.connection.application.ConnectorBindingLookup;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.dto.CallResult;
import com.bifos.assistant.hermes.application.dto.ConnectorField;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import com.bifos.assistant.hermes.application.dto.ConnectorTool;
import com.bifos.assistant.hermes.application.port.ConnectorInstallConflict;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ConnectorState;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient.ToolsetCatalogEntry;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.people.application.HermesProfileProvisioner;
import com.bifos.assistant.people.application.PersonAccessService;
import com.bifos.assistant.people.application.dto.PersonAccess;
import com.bifos.assistant.people.infra.AllowedPersonRepository;
import com.bifos.assistant.quality.application.dto.EvaluationUserStatus;
import com.bifos.assistant.quality.application.dto.EvaluationUserStatus.Missing;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 평가 전용 사용자 준비가 사용자, 에이전트, 미리 넣는 기억을 하나씩 만들고, 기본 도구와 그림·사진 도구를 실행 공간 안에서만
 * 켜는지 본다. 첫 로그인의 기본 도구 쓰기와 겹쳐도 이름이 빠지지 않는지도 본다.
 *
 * <p>Hermes 대시보드와 toolset 은 대역이고 우리 표는 실제 저장소를 쓴다.
 */
@BackendIntegrationTest
class EvaluationUserServiceTest {

    private static final String PROFILE = "eval-check";

    /** 커리어 플러그인처럼 칸이 모두 선택이고 쓰기 도구를 선언한 플러그인이다. */
    private static final ConnectorManifest CAREER = new ConnectorManifest(
        EvaluationUserService.WRITE_TOOL_CONNECTOR,
        "커리어",
        "이력서 관리, 사용자가 맡긴 문서를 읽고 갱신합니다. 공고 추천과 면접 연습, 지원할 때 쓸 경력 근거를 함께 정리합니다.",
        List.of(new ConnectorField("github_token", "CAREER_GITHUB_TOKEN", "GitHub token", "", true, false, null, null)),
        "check_connection",
        "career",
        2,
        List.of(
            new ConnectorTool("check_connection", "READ", "none", null, null),
            new ConnectorTool("update_github_profile", "WRITE", "required", null, null)),
        List.of());

    @Autowired
    EvaluationUserService service;

    @Autowired
    PersonAccessService personAccess;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    MemoryRepository memories;

    @Autowired
    MemoryService memoryService;

    @Autowired
    HermesProfileProvisioner profiles;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    HermesProfileKeyStore keyStore;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    ConnectorBindingLookup bindingLookup;

    @Autowired
    ConnectorCatalogCache catalogCache;

    @Autowired
    ConnectorBindingApplier applier;

    @Autowired
    JdbcTemplate jdbc;

    /** 대역이 기억하는 profile 마다 켜진 도구다. 실행 공간 쓰기만 그림·사진 도구를 켠다. */
    private final Map<String, List<String>> enabled = new ConcurrentHashMap<>();

    private CurrentUser admin;

    /** 켜면 첫 실행 공간 쓰기를 {@link #release} 가 열릴 때까지 붙잡는다. 첫 로그인의 기본 도구 쓰기가 늦게 닿는 경쟁을 만든다. */
    private volatile boolean holdFirst;

    private final AtomicBoolean firstWriteSeen = new AtomicBoolean();

    private final CountDownLatch release = new CountDownLatch(1);


    @BeforeEach
    void setUp() {
        bindings.deleteAll();
        connections.deleteAll();
        agents.deleteAll();
        users.deleteAll();
        people.deleteAll();
        // 카탈로그 캐시는 테스트끼리 같은 bean 이다. 앞 테스트가 읽은 커리어 플러그인이나 읽기 실패가 남지 않게 비운다.
        ReflectionTestUtils.setField(catalogCache, "readAt", null);
        ReflectionTestUtils.setField(catalogCache, "failure", null);
        doNothing().when(profiles).provision(any());
        when(toolsets.readCatalog()).thenReturn(List.of(
            new ToolsetCatalogEntry("web", "웹", ""),
            new ToolsetCatalogEntry("terminal", "셸", ""),
            new ToolsetCatalogEntry("file", "파일", ""),
            new ToolsetCatalogEntry("code_execution", "코드 실행", ""),
            new ToolsetCatalogEntry("image_gen", "그림 만들기", ""),
            new ToolsetCatalogEntry("vision", "사진 보기", ""),
            new ToolsetCatalogEntry("todo", "할 일", ""),
            new ToolsetCatalogEntry("clarify", "되묻기", ""),
            new ToolsetCatalogEntry("skills", "스킬", ""),
            new ToolsetCatalogEntry("delegation", "맡기기", ""),
            new ToolsetCatalogEntry("video_gen", "동영상 만들기", "")));
        when(toolsets.readEnabled(anyString(), anyString()))
            .thenAnswer(invocation -> enabled.getOrDefault(invocation.<String>getArgument(1), List.of("web", "skills")));
        // 실제 대시보드처럼 목록을 통째로 바꾼다. 나중에 쓴 쪽이 이긴다.
        doAnswer(invocation -> {
            holdFirstWrite();
            enabled.put(invocation.getArgument(0), List.copyOf(invocation.<List<String>>getArgument(1)));
            return null;
        }).when(toolsets).writeApiServerInSandbox(anyString(), anyList(), any());
        doAnswer(invocation -> {
            enabled.put(invocation.getArgument(0), List.copyOf(invocation.<List<String>>getArgument(1)));
            return null;
        }).when(toolsets).writeApiServer(anyString(), anyList(), any());
        AppUser saved = users.save(AppUser.of("admin@example.com", "관리자", 1L, UserRole.ADMIN));
        admin = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }


    @AfterEach
    void tearDown() {
        bindings.deleteAll();
        connections.deleteAll();
        // 위임 대상 에이전트는 자기 profile 의 key 파일을 실제 디렉터리에 쓴다.
        agents.findAll().stream().map(Agent::hermesProfile).filter(profile -> !PROFILE.equals(profile)).forEach(keyStore::delete);
    }


    private void holdFirstWrite() throws InterruptedException {
        if (holdFirst && firstWriteSeen.compareAndSet(false, true)) {
            release.await(10, TimeUnit.SECONDS);
        }
    }


    private void awaitBackground() throws InterruptedException {
        backgroundTasks.awaitIdle(Duration.ofSeconds(20));
    }


    private AppUser evaluationUser() {
        return users.findFirstByGroupIdAndEvaluationTrueOrderByIdAsc(1L).orElseThrow();
    }


    private List<Agent> agentsOf(AppUser owner) {
        return agents.findAll().stream().filter(agent -> owner.id().equals(agent.ownerUserId())).toList();
    }


    @Test
    @DisplayName("준비하면 평가 사용자와 비공개 에이전트 둘, 미리 넣는 기억과 요약 구역에 들 가상 사실이 생기고 기본 도구와 그림·사진 도구가 켜져 준비됨이다")
    void prepareCreatesEverything() throws InterruptedException {
        service.prepare(admin, PROFILE);
        awaitBackground();

        AppUser evaluation = evaluationUser();
        assertThat(evaluation.email()).isEqualTo(EvaluationUserService.EMAIL);
        assertThat(evaluation.role()).isEqualTo(UserRole.MEMBER);
        assertThat(agentsOf(evaluation)).hasSize(2).allMatch(agent -> agent.visibility() == AgentVisibility.PRIVATE);
        assertThat(agentsOf(evaluation)).extracting(Agent::name).contains(EvaluationUserService.DELEGATE_AGENT_NAME);
        assertThat(memories.findAll()).filteredOn(memory -> evaluation.id().equals(memory.ownerUserId()))
            .hasSize(1 + EvaluationFacts.FACTS.size());
        // 저장소로 읽은 줄은 복호화 도구가 없어 서비스로 읽는다
        assertThat(memoryService.readableBy(EvaluationUserService.asCurrentUser(evaluation)))
            .filteredOn(memory -> !DeployCheckItems.MEMORY_TITLE.equals(memory.title()))
            .extracting(Memory::title, Memory::summary)
            .containsExactlyInAnyOrderElementsOf(EvaluationFacts.FACTS.stream().map(fact -> tuple(fact.title(), fact.content())).toList());
        EvaluationUserStatus status = service.status(admin);
        assertThat(status.ready()).isTrue();
        assertThat(status.hermesProfile()).isEqualTo(PROFILE);
        assertThat(enabled.get(PROFILE)).contains("terminal", "file", "code_execution", "image_gen", "vision");
    }


    @Test
    @DisplayName("첫 로그인의 기본 도구 쓰기가 준비보다 늦게 닿아도 셸·파일 도구와 그림·사진 도구가 모두 남는다")
    void lateDefaultToolsetWriteKeepsEverything() throws InterruptedException {
        holdFirst = true;

        service.prepare(admin, PROFILE);
        release.countDown();
        awaitBackground();

        assertThat(firstWriteSeen).isTrue();
        assertThat(enabled.get(PROFILE)).contains("terminal", "file", "code_execution", "image_gen", "vision");
        assertThat(service.status(admin).ready()).isTrue();
    }


    @Test
    @DisplayName("켜졌던 셸 도구가 빠지면 상태가 준비되지 않음을 알리고 다시 준비하면 채운다")
    void missingShellToolIsReportedAndRefilled() throws InterruptedException {
        service.prepare(admin, PROFILE);
        awaitBackground();
        enabled.put(PROFILE, enabled.get(PROFILE).stream().filter(name -> !"terminal".equals(name)).toList());

        assertThat(service.status(admin).missing())
            .containsExactly(EvaluationUserStatus.Missing.POLICY_REGISTRATION_REQUIRED.name());

        assertThat(service.prepare(admin, PROFILE).ready()).isTrue();
        assertThat(enabled.get(PROFILE)).contains("terminal");
    }


    @Test
    @DisplayName("Hermes 가 도구 목록을 돌려주지 않으면 상태가 정책 등록 필요가 아니라 도구 목록 읽기 실패를 알린다")
    void unreadableToolsAreReportedSeparately() throws InterruptedException {
        service.prepare(admin, PROFILE);
        awaitBackground();
        when(toolsets.readEnabled(anyString(), anyString())).thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        assertThat(service.status(admin).missing()).containsExactly(EvaluationUserStatus.Missing.TOOLS_UNREADABLE.name());
    }


    @Test
    @DisplayName("두 번 준비해도 사용자, 에이전트, 기억이 하나씩이다")
    void prepareTwiceKeepsOne() throws InterruptedException {
        service.prepare(admin, PROFILE);
        awaitBackground();
        service.prepare(admin, "other-profile");

        AppUser evaluation = evaluationUser();
        assertThat(users.findAll()).filteredOn(AppUser::evaluation).hasSize(1);
        assertThat(agentsOf(evaluation)).hasSize(2);
        assertThat(memories.findAll()).filteredOn(memory -> evaluation.id().equals(memory.ownerUserId()))
            .hasSize(1 + EvaluationFacts.FACTS.size());
        assertThat(service.status(admin).hermesProfile()).isEqualTo(PROFILE);
    }


    @Test
    @DisplayName("실행 공간이 없으면 준비는 끝나고 정책 등록 필요를 알리며 셸 도구를 실행 공간 밖으로 켜지 않는다")
    void sandboxUnavailableReportsPolicyRegistration() throws InterruptedException {
        doThrow(new ApiException(ErrorCode.AGENT_SANDBOX_UNAVAILABLE, "no sandbox"))
            .when(toolsets).writeApiServerInSandbox(anyString(), anyList(), any());

        service.prepare(admin, PROFILE);
        awaitBackground();

        assertThat(service.status(admin).missing())
            .containsExactly(EvaluationUserStatus.Missing.POLICY_REGISTRATION_REQUIRED.name());
        assertThat(agentsOf(evaluationUser())).hasSize(2);
        verify(toolsets, never()).writeApiServer(
            eq(PROFILE), argThat(names -> names.contains("terminal") || names.contains("file")), any());
    }


    @Test
    @DisplayName("평가 사용자가 없으면 상태가 사용자 없음이다")
    void statusWithoutUser() {
        assertThat(service.status(admin).missing()).containsExactly(EvaluationUserStatus.Missing.USER.name());
    }


    @Test
    @DisplayName("관리자 사용자 목록 항목이 평가 사용자를 평가용으로 표시한다")
    void personAccessMarksEvaluation() throws InterruptedException {
        service.prepare(admin, PROFILE);
        awaitBackground();

        List<PersonAccess> listed = new ArrayList<>(personAccess.list());

        assertThat(listed).filteredOn(entry -> entry.person().email().equals(EvaluationUserService.EMAIL))
            .singleElement()
            .matches(PersonAccess::evaluation);
    }


    /** 카탈로그에 커리어 플러그인을 두고, 대시보드가 확인 도구를 통과시키고 붙이기를 gateway 의 다음 맞추기에 반영하겠다고 답하게 한다. */
    private void careerInstalled() {
        when(connector.readCatalog()).thenReturn(List.of(CAREER));
        when(connector.call(anyString(), anyString(), anyMap(), nullable(String.class)))
            .thenReturn(CallResult.success(JsonMapper.builder().build().readTree("{\"ok\":true}")));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true));
        when(connector.readConnector(anyString(), anyString()))
            .thenReturn(new ConnectorState("p", true, true, false, true, HermesConnectorClient.MODE_BIND));
        when(connector.probe(anyString(), anyString()))
            .thenReturn(new ProbeResult(true, List.of("check_connection", "update_github_profile")));
        ReflectionTestUtils.setField(catalogCache, "readAt", null);
    }


    @Test
    @DisplayName("커리어 플러그인이 있으면 준비가 칸을 비운 연결을 만들어 기본 비서에 붙이고 쓰기 도구가 붙었다고 답한다")
    void prepareBindsWriteToolPlugin() throws InterruptedException {
        careerInstalled();

        service.prepare(admin, PROFILE);
        awaitBackground();

        AppUser evaluation = evaluationUser();
        Agent primary = service.primaryAgent(EvaluationUserService.asCurrentUser(evaluation)).orElseThrow();
        assertThat(bindingLookup.bindsWriteTool(primary.id())).as("gateway 가 반영하기 전").isFalse();
        assertThat(service.status(admin).missing()).as("gateway 가 반영하기 전").containsExactly(Missing.WRITE_TOOL_APPLYING.name());
        // 실제 사용자의 바인딩과 같은 반영 주기가 예정 시각에 다시 확인해 READY 로 바꾼다.
        jdbc.update("UPDATE agent_connector_binding SET apply_due_at = ?", Timestamp.from(Instant.parse("2020-01-01T00:00:00Z")));
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false));
        assertThat(applier.applyDue()).isEqualTo(2);

        ConnectorConnection connection = connections.findByUserIdAndConnectorId(evaluation.id(), EvaluationUserService.WRITE_TOOL_CONNECTOR).orElseThrow();
        assertThat(connection.status()).isEqualTo(ConnectionStatus.READY);
        assertThat(connection.fields().values()).isEmpty();
        assertThat(bindings.findByAgentId(primary.id())).singleElement().extracting(ConnectorBinding::status).isEqualTo(BindingStatus.READY);
        assertThat(bindingLookup.bindsWriteTool(primary.id())).isTrue();
        assertThat(service.status(admin).ready()).isTrue();
    }


    @Test
    @DisplayName("기본 비서 연결만 성공하고 담당 연결이 거절되면 준비 상태에 담당이 빠졌다고 표시한다")
    void reportsMissingSpecialist() throws InterruptedException {
        careerInstalled();
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(false, false, true))
            .thenThrow(new ConnectorInstallConflict())
            .thenReturn(new InstallResult(false, false));

        service.prepare(admin, PROFILE);
        awaitBackground();

        jdbc.update("UPDATE agent_connector_binding SET apply_due_at = ?", Timestamp.from(Instant.parse("2020-01-01T00:00:00Z")));
        assertThat(applier.applyDue()).isEqualTo(1);
        assertThat(service.status(admin).missing()).containsExactly(Missing.CAREER_SPECIALIST.name());
    }


    @Test
    @DisplayName("두 번 준비해도 같은 커리어 연결을 기본 비서와 비공개 담당에 한 번씩만 붙인다")
    void prepareTwiceKeepsOneConnection() throws InterruptedException {
        careerInstalled();

        service.prepare(admin, PROFILE);
        awaitBackground();
        service.prepare(admin, PROFILE);

        AppUser evaluation = evaluationUser();
        assertThat(connections.findAll()).filteredOn(connection -> evaluation.id().equals(connection.userId())).hasSize(1);
        Agent primary = service.primaryAgent(EvaluationUserService.asCurrentUser(evaluation)).orElseThrow();
        Agent specialist = agentsOf(evaluation).stream().filter(agent -> "커리어 담당".equals(agent.name())).findFirst().orElseThrow();
        assertThat(specialist.visibility()).isEqualTo(AgentVisibility.PRIVATE);
        assertThat(specialist.description()).contains("공고 추천", "면접 연습");
        assertThat(agentsOf(evaluation)).filteredOn(agent -> "커리어 담당".equals(agent.name())).hasSize(1);
        assertThat(bindings.findByAgentId(primary.id())).hasSize(1);
        assertThat(bindings.findByAgentId(specialist.id())).hasSize(1);
        verify(connector, times(2))
            .bindConnector(anyString(), eq(EvaluationUserService.WRITE_TOOL_CONNECTOR), anyString(), anyString(), nullable(String.class));
    }


    @Test
    @DisplayName("이미 준비한 기본 비서가 담당과 같은 이름이어도 별도의 커리어 담당을 준비한다")
    void keepsPrimarySeparateFromSpecialist() throws InterruptedException {
        when(connector.readCatalog()).thenReturn(List.of());
        ReflectionTestUtils.setField(catalogCache, "readAt", null);
        service.prepare(admin, PROFILE);
        awaitBackground();
        AppUser evaluation = evaluationUser();
        service.namePrimary(EvaluationUserService.asCurrentUser(evaluation), "커리어 담당");

        careerInstalled();
        service.prepare(admin, PROFILE);
        awaitBackground();

        assertThat(agentsOf(evaluation)).filteredOn(agent -> "커리어 담당".equals(agent.name()))
            .hasSize(2).allSatisfy(agent -> assertThat(bindings.findByAgentId(agent.id())).hasSize(1));
    }


    @Test
    @DisplayName("커리어 플러그인이 카탈로그에 없으면 준비는 끝나고 연결을 만들지 않는다")
    void prepareWithoutCareerStillSucceeds() throws InterruptedException {
        when(connector.readCatalog()).thenReturn(List.of());
        ReflectionTestUtils.setField(catalogCache, "readAt", null);

        service.prepare(admin, PROFILE);
        awaitBackground();

        assertThat(connections.findAll()).isEmpty();
        assertThat(bindings.findAll()).isEmpty();
        assertThat(service.status(admin).ready()).isTrue();
    }


    @Test
    @DisplayName("대시보드가 재시작이 필요하다고 답하면 바인딩이 반영 대기에 머물고 상태가 재시작 대기를 알린다")
    void restartRequiredBindingIsNotReady() throws InterruptedException {
        careerInstalled();
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenReturn(new InstallResult(true, false));

        EvaluationUserStatus prepared = service.prepare(admin, PROFILE);
        awaitBackground();

        assertThat(prepared.ready()).isFalse();
        assertThat(bindings.findAll()).hasSize(2).extracting(ConnectorBinding::status).containsOnly(BindingStatus.PENDING);
        assertThat(service.status(admin).missing()).containsExactly(Missing.WRITE_TOOL_RESTART_REQUIRED.name());
    }


    @Test
    @DisplayName("쓰기 도구 바인딩의 자동 반영이 실패하면 상태가 반영 대기가 아니라 자동 반영 실패를 알린다")
    void applyFailedBindingIsReportedSeparately() throws InterruptedException {
        careerInstalled();
        service.prepare(admin, PROFILE);
        awaitBackground();
        // 예약 반영이 카탈로그나 probe 를 읽지 못하면 PENDING 으로 두고 예정 시각을 비운 채 실패 시각을 적는다.
        jdbc.update("UPDATE agent_connector_binding SET apply_due_at = NULL, apply_failed_at = ?",
            Timestamp.from(Instant.parse("2020-01-01T00:00:00Z")));

        assertThat(service.status(admin).missing()).containsExactly(Missing.WRITE_TOOL_APPLY_FAILED.name());
    }


    @Test
    @DisplayName("대시보드가 붙이기를 거절해 바인딩이 지워지면 준비는 끝나지만 상태가 쓰기 도구 바인딩 없음을 알린다")
    void rejectedBindingIsReportedUnbound() throws InterruptedException {
        careerInstalled();
        when(connector.bindConnector(anyString(), anyString(), anyString(), anyString(), nullable(String.class)))
            .thenThrow(new ConnectorInstallConflict());

        EvaluationUserStatus prepared = service.prepare(admin, PROFILE);
        awaitBackground();

        assertThat(bindings.findAll()).isEmpty();
        assertThat(prepared.missing()).containsExactly(Missing.WRITE_TOOL_UNBOUND.name());
        assertThat(service.status(admin).missing()).containsExactly(Missing.WRITE_TOOL_UNBOUND.name());
    }


    @Test
    @DisplayName("준비 뒤 쓰기 도구 바인딩이 떨어져 나가면 상태가 바인딩 없음을 알리고 다시 준비하면 다시 붙인다")
    void missingBindingIsReportedAndRebound() throws InterruptedException {
        careerInstalled();
        service.prepare(admin, PROFILE);
        awaitBackground();
        bindings.deleteAll();

        assertThat(service.status(admin).missing()).containsExactly(Missing.WRITE_TOOL_UNBOUND.name());

        assertThat(service.prepare(admin, PROFILE).missing()).containsExactly(Missing.WRITE_TOOL_APPLYING.name());
        assertThat(bindings.findAll()).hasSize(2);
    }


    @Test
    @DisplayName("플러그인 카탈로그를 읽지 못하면 상태가 바인딩 없음이 아니라 쓰기 도구 확인 실패를 알린다")
    void unreadableCatalogIsReportedSeparately() throws InterruptedException {
        service.prepare(admin, PROFILE);
        awaitBackground();
        when(connector.readCatalog()).thenThrow(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));
        ReflectionTestUtils.setField(catalogCache, "readAt", null);

        assertThat(service.status(admin).missing()).containsExactly(Missing.WRITE_TOOL_UNREADABLE.name());
    }
}
