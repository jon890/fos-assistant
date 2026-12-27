package com.bifos.assistant.chat.modelchoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.chat.modelchoice.application.ModelExecutionStart;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.chat.modelchoice.application.dto.StartKind;
import com.bifos.assistant.chat.modelchoice.application.port.PersonalCredentialFailures;
import com.bifos.assistant.chat.modelchoice.domain.ModelResolutionFailure;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestSharedQuotaGate;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

/** 공용 범주 실행도 에이전트 잠금 안에서 다시 읽은 공개 범위로 권한을 본 뒤 시작하는지 본다(스펙 open-agent-tools REQ4). */
class ModelExecutionStartTest {

    private static final CurrentUser MEMBER = new CurrentUser(8L, "member@example.com", "사용자", 1L, UserRole.MEMBER);

    private final AgentProfileChanges profileChanges = mock(AgentProfileChanges.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<PersonalCredentialFailures> failures = mock(ObjectProvider.class);
    private final ModelExecutionStart start = new ModelExecutionStart(profileChanges, failures, TestSharedQuotaGate.withQuotaLeft());


    @Test
    @DisplayName("그룹 공개일 때 받은 일이라도 잠금 안에서 다시 읽은 에이전트가 비공개면 공용 범주 실행을 시작하지 않는다")
    void refusesSharedRunAfterAgentTurnedPrivate() {
        Agent stale = agent(AgentVisibility.GROUP);
        Agent current = agent(AgentVisibility.PRIVATE);
        lockedReads(current);
        AtomicBoolean begun = new AtomicBoolean();

        assertThatThrownBy(() -> start.start(MEMBER, stale, StartKind.NEW_REQUEST, agent -> shared(), (agent, tier, scope) -> begun.getAndSet(true)))
            .isInstanceOf(ModelResolutionFailure.class)
            .satisfies(ex -> assertThat(((ApiException)((ModelResolutionFailure)ex).failure()).code())
                .isEqualTo(ErrorCode.AGENT_NOT_FOUND));
        assertThat(begun).isFalse();
    }


    @Test
    @DisplayName("다시 읽은 에이전트를 쓸 수 있으면 그 에이전트로 공용 범주 실행을 시작한다")
    void startsSharedRunWithLockedAgent() {
        Agent current = agent(AgentVisibility.GROUP);
        lockedReads(current);

        Agent started = start.start(MEMBER, agent(AgentVisibility.GROUP), StartKind.NEW_REQUEST, agent -> shared(), (agent, tier, scope) -> agent).execution();

        assertThat(started).isSameAs(current);
    }


    @SuppressWarnings("unchecked")
    private void lockedReads(Agent current) {
        when(profileChanges.locked(eq(42L), any())).thenAnswer(call -> ((Function<Agent, Object>)call.getArgument(1)).apply(current));
    }


    private static ResolvedModelTier shared() {
        return new ResolvedModelTier(null, null, null);
    }


    private static Agent agent(AgentVisibility visibility) {
        Agent agent = Agent.of(
            "start", "시작", "start", "http://agent-runtime.test/p/start", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, visibility, 7L);
        ReflectionTestUtils.setField(agent, "id", 42L);
        return agent;
    }
}
