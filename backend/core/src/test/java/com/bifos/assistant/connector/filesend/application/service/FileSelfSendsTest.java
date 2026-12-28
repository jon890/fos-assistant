package com.bifos.assistant.connector.filesend.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.filesend.application.FileSends;
import com.bifos.assistant.connector.filesend.application.dto.FileSent;
import com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown;
import com.bifos.assistant.mcp.tool.file.application.dto.SelfFileMailOutcome;
import com.bifos.assistant.mcp.tool.file.application.dto.SelfFileMailOutcome.Connection;
import com.bifos.assistant.mcp.tool.file.application.dto.SelfFileMailOutcome.Status;
import com.bifos.assistant.shared.contract.connectors.FileSendTargetView;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FileSelfSendsTest {
    private static final FileSendTargetView NOTES = new FileSendTargetView("demo-notes", "내 메모로 보내기", 10L);
    private static final FileSendTargetView MAIL = new FileSendTargetView("demo-mail", "내 메일로 보내기", 10L);

    private final FileSends sends = mock(FileSends.class);
    private final FileSelfSends mail = new FileSelfSends(sends);


    @Test
    @DisplayName("연결이 하나면 고르지 않아도 그 연결로 보내고, 없으면 보내지 않고 연결이 없다고 한다")
    void usesTheOnlyConnection() {
        when(sends.knownTargets(7L)).thenReturn(List.of(NOTES)).thenReturn(List.of());
        when(sends.send(7L, "demo-notes", 31L, "run-1")).thenReturn(new FileSent(true, false, "member@example.com", "확인서.pdf"));

        assertThat(mail.send(7L, 31L, null, "run-1")).isEqualTo(new SelfFileMailOutcome(Status.SENT, false, "확인서.pdf", "member@example.com", List.of()));
        assertThat(mail.send(7L, 31L, null, "run-1").status()).isEqualTo(Status.NOT_CONNECTED);
    }


    @Test
    @DisplayName("연결이 여럿이면 보내지 않고 고를 연결을 주며, 고른 연결로만 보내고 모르는 연결이면 다시 고르게 한다")
    void asksWhichConnection() {
        when(sends.knownTargets(7L)).thenReturn(List.of(NOTES, MAIL));
        when(sends.send(7L, "demo-mail", 31L, "run-1")).thenReturn(new FileSent(false, true, "member@example.com", "확인서.pdf"));

        for (String given : new String[] {null, "other"}) {
            assertThat(mail.send(7L, 31L, given, "run-1")).isEqualTo(new SelfFileMailOutcome(Status.CHOOSE_CONNECTION, false, null, null,
                List.of(new Connection("demo-notes", "내 메모로 보내기"), new Connection("demo-mail", "내 메일로 보내기"))));
        }
        verify(sends, never()).send(anyLong(), any(), anyLong(), any());

        assertThat(mail.send(7L, 31L, "demo-mail", "run-1")).isEqualTo(new SelfFileMailOutcome(Status.UNKNOWN, true, "확인서.pdf", "member@example.com", List.of()));
    }


    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"ARTIFACT_NOT_FOUND,NOT_FOUND", "VALIDATION_FAILED,REFUSED", "FILE_SEND_TOO_LARGE,TOO_LARGE", "CONNECTOR_NOT_FOUND,NOT_CONNECTED",
        "CONNECTOR_FORBIDDEN,RECONNECT", "CONNECTOR_CREDENTIAL_REJECTED,RECONNECT", "CONNECTOR_RATE_LIMITED,UNAVAILABLE", "CONNECTOR_UNAVAILABLE,UNAVAILABLE"})
    @DisplayName("보내지 않은 까닭을 도구의 상태로 바꾼다")
    void explainsRefusal(ErrorCode code, Status status) {
        when(sends.knownTargets(7L)).thenReturn(List.of(NOTES));
        when(sends.send(7L, "demo-notes", 31L, "run-1")).thenThrow(new ApiException(code, "refused"));

        assertThat(mail.send(7L, 31L, null, "run-1")).isEqualTo(SelfFileMailOutcome.of(status));
    }


    @Test
    @DisplayName("연결 목록을 읽지 못하면 연결이 없다고 하지 않고, 보내다 멈춘 요청은 보냈는지 모른다고 한다")
    void keepsUnknownApart() {
        when(sends.knownTargets(7L)).thenThrow(new IllegalStateException("catalog"));
        assertThat(mail.send(7L, 31L, null, "run-1").status()).isEqualTo(Status.UNAVAILABLE);

        FileSends aborted = mock(FileSends.class);
        when(aborted.knownTargets(7L)).thenReturn(List.of(NOTES));
        when(aborted.send(7L, "demo-notes", 31L, "run-1")).thenThrow(new ConnectorExecutionUnknown());
        assertThat(new FileSelfSends(aborted).send(7L, 31L, null, "run-1").status()).isEqualTo(Status.UNKNOWN);
    }
}
