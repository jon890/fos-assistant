package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProactiveCheckGuardTest {

    @Test
    @DisplayName("프로필 처음 나누기에서는 위임과 브라우저 켜기를 거절하고 하루 정리에서는 허용한다")
    @SuppressWarnings("unchecked")
    void restrictedMemoryCannotDelegateOrStartBrowser() {
        ProactiveCheckRepository repository = mock(ProactiveCheckRepository.class);
        HermesConnectorClient installs = mock(HermesConnectorClient.class);
        ProactiveCheckGuard guard = new ProactiveCheckGuard(repository, mock(LiveProperties.class),
            mock(ConversationRepository.class), installs, mock(ServiceTimeProperties.class), Clock.systemUTC());
        BrowserStartPolicy browser = new BrowserStartPolicy(guard);
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.treeRootId()).thenReturn(31L);
        ProactiveCheck check = mock(ProactiveCheck.class);
        when(check.trigger()).thenReturn(CheckTrigger.PROFILE_SEED);
        when(repository.findByRootExecutionId(31L)).thenReturn(Optional.of(check));
        Agent target = mock(Agent.class);
        when(target.hermesProfile()).thenReturn("test-profile");
        when(installs.readToolGuard("test-profile")).thenReturn(true);

        assertThat(guard.delegateAllowed(origin, target)).isFalse();
        assertThat(browser.canStart(origin)).isFalse();
        verify(installs, never()).readToolGuard("test-profile");

        when(check.trigger()).thenReturn(CheckTrigger.MEMORY_ORGANIZE);
        assertThat(guard.delegateAllowed(origin, target)).isTrue();
        assertThat(browser.canStart(origin)).isTrue();
    }
}
