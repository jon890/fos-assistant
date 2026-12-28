package com.bifos.assistant.task.directedwrite.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.chat.conversation.application.TypedMessages;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.connector.connection.application.ConnectorBindingLookup;
import com.bifos.assistant.connector.site.config.OwnServiceProperties;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionTemplate;

/** 이 서비스의 주소 설정이 틀리면 화면을 막지 못하므로 시킨 쓰기를 열지 않는다. */
@ExtendWith(OutputCaptureExtension.class)
class DirectedWriteHostsTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private final PrimaryAgents primaryAgents = mock(PrimaryAgents.class);


    @Test
    @DisplayName("호스트 이름이 아닌 값이 있으면 열린 도구를 찾지 않고, 기동 때 값 없이 알린다")
    void malformedHostClosesWrites(CapturedOutput output) {
        DirectedWriteReader reader = reader("https://assistant.example:8443");

        assertThat(reader.openTools(OWNER)).isEmpty();
        verify(primaryAgents, never()).of(any());
        reader.warnMalformedHosts();
        assertThat(output.getAll()).contains("assistant.own-service.hosts", "1개").doesNotContain("assistant.example");
    }


    @Test
    @DisplayName("맞게 적은 호스트면 기본 비서의 도구를 찾고 알리지 않는다")
    void plainHostLooksUpTools(CapturedOutput output) {
        DirectedWriteReader reader = reader("assistant.example");

        reader.openTools(OWNER);
        verify(primaryAgents).of(OWNER);
        reader.warnMalformedHosts();
        assertThat(output.getAll()).doesNotContain("assistant.own-service.hosts");
    }


    private DirectedWriteReader reader(String host) {
        return new DirectedWriteReader(primaryAgents, mock(ConnectorBindingLookup.class),
            LiveProperties.fixed(OwnServiceProperties.class, new OwnServiceProperties(List.of(host))), mock(DirectedWriteJudge.class), mock(TypedMessages.class),
            mock(TaskRunRepository.class), mock(TaskRepository.class), mock(TransactionTemplate.class));
    }
}
