package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentIntroduction;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.user.application.UserProvisioningService;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * 첫 로그인에 에이전트를 저장하지 못하면 사용자 저장도 함께 되돌려지는지, 저장했으면 커밋 뒤에 기본 도구를 켜는지 본다.
 *
 * <p>테스트 클래스에 트랜잭션을 두지 않는다. 두면 {@code resolve} 의 트랜잭션이 테스트의 트랜잭션에 합류해
 * 되돌려진 것을 볼 수 없다.
 */
@BackendIntegrationTest
class FirstAgentCreatorTest {

    private static final String EMAIL = "uncle@example.com";
    private static final String NAME = "삼촌";
    private static final String PROFILE = "uncle";

    @Autowired
    UserProvisioningService provisioning;

    @Autowired
    AppUserRepository users;

    @Autowired
    AllowedPersonRepository people;

    /** 에이전트 저장이 실패하는 경우를 만들려면 저장소가 던지게 할 수 있어야 한다. */
    @Autowired
    AgentRepository agents;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;


    @BeforeEach
    void setUp() {
        reset(toolsets);
        agents.deleteAll();
        users.deleteAll();
        people.deleteAll();
        people.save(AllowedPerson.of(EMAIL, NAME, PROFILE));
    }


    @Test
    @DisplayName("에이전트 저장이 실패하면 그 예외를 그대로 던지고 사용자도 남기지 않는다")
    void rethrowsAndLeavesNoUserWhenAgentSaveFails() {
        DataIntegrityViolationException failure = new DataIntegrityViolationException("에이전트 저장 실패");
        doThrow(failure).when(agents).save(any(Agent.class));

        assertThatThrownBy(() -> provisioning.resolve(EMAIL, NAME)).isSameAs(failure);

        assertThat(users.findByEmail(EMAIL))
            .as("에이전트를 저장하지 못했으면 같은 트랜잭션의 사용자 저장도 되돌려져야 한다")
            .isEmpty();
        assertThat(agents.count()).as("에이전트 줄도 남지 않아야 한다").isZero();
    }


    @Test
    @DisplayName("첫 로그인이 커밋되면 사용자 실행 공간에서 내장 위임을 뺀 기본 도구를 켠다")
    void appliesDefaultToolsetsWithOwnerSandboxKeyAfterCommit() throws InterruptedException {
        when(toolsets.readEnabled(anyString(), eq(PROFILE))).thenReturn(List.of("fos-assistant", "fos-attachments"));

        provisioning.resolve(EMAIL, NAME);
        backgroundTasks.awaitIdle(Duration.ofSeconds(5));

        Long userId = users.findByEmail(EMAIL).orElseThrow().id();
        verify(toolsets)
            .writeApiServerInSandbox(
                PROFILE,
                List.of("web", "vision", "todo", "clarify", "skills", "terminal", "file", "code_execution",
                    "image_gen", "video_gen", "fos-assistant", "fos-attachments"),
                "u" + userId);
    }


    @Test
    @DisplayName("새 사용자의 기본 비서는 「그림 만들기」 가 켜지면 더 기다리지 않는다")
    void newPrimaryAgentStopsWaitingOnceImageToolsetIsOn() throws InterruptedException {
        when(toolsets.readEnabled(anyString(), eq(PROFILE)))
            .thenReturn(List.of("fos-assistant", "fos-attachments"))
            .thenReturn(List.of("web", "vision", "todo", "clarify", "skills", "terminal", "file", "code_execution",
                "image_gen", "video_gen", "fos-assistant", "fos-attachments"));

        provisioning.resolve(EMAIL, NAME);
        backgroundTasks.awaitIdle(Duration.ofSeconds(5));

        assertThat(agents.findByCode(PROFILE).orElseThrow().pendingToolsets()).isEmpty();
    }


    @Test
    @DisplayName("실행 공간이 없어 「그림 만들기」 가 빠진 새 기본 비서는 켜질 때까지 기다리는 목록에 남는다")
    void newPrimaryAgentKeepsWaitingWithoutSandbox() throws InterruptedException {
        when(toolsets.readEnabled(anyString(), eq(PROFILE))).thenReturn(List.of("fos-assistant", "fos-attachments"));
        doThrow(new ApiException(ErrorCode.AGENT_SANDBOX_UNAVAILABLE, "no sandbox"))
            .when(toolsets)
            .writeApiServerInSandbox(anyString(), anyList(), anyString());

        provisioning.resolve(EMAIL, NAME);
        backgroundTasks.awaitIdle(Duration.ofSeconds(5));

        verify(toolsets).writeApiServer(eq(PROFILE), eq(List.of("web", "todo", "clarify", "skills", "fos-assistant", "fos-attachments")), anyString());
        assertThat(agents.findByCode(PROFILE).orElseThrow().pendingToolsets()).containsExactly("image_gen");
    }


    @Test
    @DisplayName("에이전트 저장이 실패해 로그인이 되돌려지면 기본 도구를 켜지 않는다")
    void doesNotApplyDefaultToolsetsWhenSignInRollsBack() throws InterruptedException {
        doThrow(new DataIntegrityViolationException("에이전트 저장 실패")).when(agents).save(any(Agent.class));

        assertThatThrownBy(() -> provisioning.resolve(EMAIL, NAME)).isInstanceOf(DataIntegrityViolationException.class);
        backgroundTasks.awaitIdle(Duration.ofSeconds(5));

        verify(toolsets, never()).writeApiServerInSandbox(anyString(), anyList(), anyString());
        verify(toolsets, never()).writeApiServer(anyString(), anyList(), anyString());
    }


    @Test
    @DisplayName("기본 도구를 켜지 못해도 로그인은 끝난다")
    void signInSucceedsWhenDefaultToolsetsFail() throws InterruptedException {
        when(toolsets.readEnabled(anyString(), eq(PROFILE))).thenThrow(new IllegalStateException("Hermes 가 멈췄다"));

        provisioning.resolve(EMAIL, NAME);
        backgroundTasks.awaitIdle(Duration.ofSeconds(5));

        assertThat(users.findByEmail(EMAIL)).isPresent();
        assertThat(agents.count()).isEqualTo(1);
    }


    @Test
    @DisplayName("첫 에이전트는 표시 이름이 아니라 기본 비서의 이름과 소개로 만든다")
    void createsFirstAgentAsPrimaryAssistant() throws InterruptedException {
        provisioning.resolve(EMAIL, NAME);
        backgroundTasks.awaitIdle(Duration.ofSeconds(5));

        Agent first = agents.findByCode(PROFILE).orElseThrow();
        assertThat(first.name()).isEqualTo(AgentIntroduction.PRIMARY_NAME);
        assertThat(first.description()).isEqualTo(AgentIntroduction.PRIMARY_DESCRIPTION);
    }
}
