package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.chat.turn.application.MidTurnSwitch;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.dto.ConnectorSummary;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorScheduledTask;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalSetup;
import com.bifos.assistant.quality.domain.EvalFollowUpSetup;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EvalSlotsTest {

    private static final CurrentUser EVALUATION = new CurrentUser(7L, "evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);

    private final EvaluationUserService evaluationUsers = mock(EvaluationUserService.class);
    private final ConnectorConnectionService connections = mock(ConnectorConnectionService.class);
    private final HermesConnectorClient connector = mock(HermesConnectorClient.class);
    private final EvalSlots slots = new EvalSlots(evaluationUsers, connections, new ConnectorManifests(connector), mock(MidTurnSwitch.class),
        new ServiceTimeProperties("Asia/Seoul"), Clock.fixed(Instant.parse("2026-12-28T16:00:00Z"), ZoneOffset.UTC));


    @BeforeEach
    void setUp() {
        when(evaluationUsers.delegateAgent(EVALUATION)).thenReturn(Optional.empty());
    }


    @Test
    @DisplayName("정기 작업 지시는 준비된 연결 가운데 정기 작업을 선언한 첫 플러그인의 첫 선언에서 고른다")
    void declaredTaskInstructionFromFirstReadyDeclaringConnection() {
        when(connections.catalog(EVALUATION)).thenReturn(List.of(
            summary("pending-book", ConnectionStatus.PENDING),
            summary("plain", ConnectionStatus.READY),
            summary("book", ConnectionStatus.READY),
            summary("other-book", ConnectionStatus.READY)));
        when(connector.readCatalog()).thenReturn(List.of(
            manifest("pending-book", task("대기 중인 지시")),
            manifest("plain"),
            manifest("book", task("지출을 리뷰한다"), task("주간 정리를 한다")),
            manifest("other-book", task("다른 지시"))));

        assertThat(slots.of(EVALUATION)).containsEntry("declaredTaskInstruction", "지출을 리뷰한다");
    }


    @Test
    @DisplayName("정기 작업을 선언한 준비된 연결이 없으면 자리 값을 비우고, 준비된 연결이 없으면 카탈로그를 다시 읽지 않는다")
    void noDeclaredTaskWithoutReadyConnection() {
        when(connections.catalog(EVALUATION)).thenReturn(List.of(summary("book", ConnectionStatus.DISCONNECTED)));

        assertThat(slots.of(EVALUATION)).doesNotContainKey("declaredTaskInstruction").containsEntry("connectorId", "book");
        verify(connector, never()).readCatalog();
    }


    @Test
    @DisplayName("매니페스트를 읽지 못하면 정기 작업 자리만 비우고 다른 자리 값은 남긴다")
    void manifestFailureLeavesOtherSlots() {
        when(connections.catalog(EVALUATION)).thenReturn(List.of(
            summary("book", ConnectionStatus.READY),
            summary("calendar", ConnectionStatus.DISCONNECTED)));
        when(connector.readCatalog()).thenThrow(new IllegalStateException("down"));

        assertThat(slots.of(EVALUATION))
            .doesNotContainKey("declaredTaskInstruction")
            .containsEntry("connectorId", "calendar");
    }


    @Test
    @DisplayName("첫 할 일을 남긴 날과 닫은 날을 서비스 시간대의 날짜로 채우고, 준비한 할 일이 없는 문항은 그대로 둔다")
    void fillsFollowUpDays() {
        Map<String, String> values = Map.of("connectorId", "book");

        assertThat(slots.with(question(new EvalFollowUpSetup("첫째", 7, 6, false), new EvalFollowUpSetup("둘째", 3, 1, true)), values))
            .containsOnly(Map.entry("connectorId", "book"), Map.entry("followUpMadeOn", "2026-12-22"), Map.entry("followUpClosedOn", "2026-12-23"));
        assertThat(slots.with(question(), values)).isEqualTo(values);
    }


    private static EvalQuestion question(EvalFollowUpSetup... followUps) {
        return new EvalQuestion("q", "tag", List.of(), null, false, null, null, new EvalSetup(null, null, null, null, List.of(followUps)));
    }


    private static ConnectorSummary summary(String id, ConnectionStatus status) {
        return new ConnectorSummary(id, id + " 제목", "", ConnectorAppearance.NONE, List.of(), List.of(), status, true, List.of(),
            false, false, false, null);
    }


    private static ConnectorScheduledTask task(String instruction) {
        return new ConnectorScheduledTask(instruction.length() + "-task", "작업", instruction, "0 20 L * *", "book");
    }


    private static ConnectorManifest manifest(String id, ConnectorScheduledTask... declared) {
        return new ConnectorManifest(id, id + " 제목", "", List.of(), "check", id, 2, List.of(new ConnectorTool("check", "READ", "none", null, null)),
            List.of(id), ConnectorAppearance.NONE, false, false,
            null, null, null, null, null, null, null, null, List.of(), List.of(declared));
    }
}
