package com.bifos.assistant.connector.connection.application;

import static com.bifos.assistant.connector.action.domain.ToolPolicyDecision.CheckBoundary.DIRECTED_WRITE;
import static com.bifos.assistant.connector.action.domain.ToolPolicyDecision.CheckBoundary.VIEW_ONLY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision.CheckBoundary;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.infra.HttpHermesConnectorClient;
import com.bifos.assistant.hermes.infra.SandboxAttachmentDirectory;
import com.bifos.assistant.testsupport.TestHermesProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Gmail 의 실제 {@code assistant.json} 이 예약 작업에 무엇을 여는지 본다. 카탈로그 자료는 대시보드 plugin 의 실제 producer 가 만들고,
 * hermes-python 검사가 둘이 같은지 대조한다.
 */
class GmailScheduledWritePolicyTest {
    @TempDir
    Path attachments;
    private ConnectorManifest gmail;


    @BeforeEach
    void readCatalog() throws Exception {
        String base = "https://dashboard.example.test";
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        HttpHermesConnectorClient client = new HttpHermesConnectorClient(
            TestHermesProperties.of("unused", base, "test-dashboard-token", base),
            new SandboxAttachmentDirectory(attachments.toString()));
        ReflectionTestUtils.setField(client, "client", builder.build());
        server.expect(requestTo(base + "/api/connectors/catalog?include=standard")).andRespond(withSuccess(
            Files.readString(Path.of("../test/resources/connector-argument-catalog.json")), MediaType.APPLICATION_JSON));
        gmail = client.readCatalog().getFirst();
    }


    @Test
    @DisplayName("지시가 시킨 예약 작업은 바깥으로 나가지 않는다고 선언해 연 쓰기만 하고, 선언하지 않은 쓰기는 거절한다")
    void directedRunFollowsDeclaration() {
        for (ConnectorTool tool : writes()) {
            ToolPolicy policy = policyOf(tool);
            ToolPolicyDecision decision = decide(policy, DIRECTED_WRITE);
            if (policy.scheduledWrite() == null) {
                assertThat(decision.denyReason()).as(tool.name()).isEqualTo(ActionDenyReason.READ_ONLY_RUN);
            } else {
                assertThat(tool.outbound()).as(tool.name()).isFalse();
                assertThat(decision.decision()).as(tool.name()).isEqualTo(ActionDecision.ALLOWED);
            }
        }
        assertThat(writes()).extracting(tool -> policyOf(tool).scheduledWrite() != null).contains(true, false);
    }


    @Test
    @DisplayName("시키지 않은 예약 작업에서는 연 도구까지 모든 쓰기를 읽기만 하는 실행으로 거절한다")
    void undirectedRunKeepsAllWritesClosed() {
        for (ConnectorTool tool : writes()) {
            assertThat(decide(policyOf(tool), VIEW_ONLY).denyReason()).as(tool.name()).isEqualTo(ActionDenyReason.READ_ONLY_RUN);
        }
    }


    @Test
    @DisplayName("휴지통 선언은 되살린 메일을 견줄 번호 칸과 되살리기 도구까지 읽힌다")
    void trashDeclarationNamesItsUndo() {
        assertThat(ConnectorToolPolicies.find(gmail, "trash_messages").orElseThrow().scheduledWrite())
            .isEqualTo(new ConnectorScheduledWrite("subjects", "message_ids", "restore_messages"));
    }


    private List<ConnectorTool> writes() {
        return gmail.tools().stream().filter(tool -> policyOf(tool).risk() != ToolRisk.READ).toList();
    }


    private ToolPolicy policyOf(ConnectorTool tool) {
        return ConnectorToolPolicies.find(gmail, tool.name()).orElseThrow();
    }


    private static ToolPolicyDecision decide(ToolPolicy policy, CheckBoundary boundary) {
        return ToolPolicyDecision.decide(ConnectionStatus.READY, true, 2, Optional.of(policy), false, false, false, 2, boundary, true);
    }
}
