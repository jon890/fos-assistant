package com.bifos.assistant.connector.financial.application;

import com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.application.ConnectorToolPolicies;
import com.bifos.assistant.connector.financial.application.dto.ConnectorExecutionCatalog;
import com.bifos.assistant.connector.financial.application.dto.ConnectorExecutionReadContext;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionExecution;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.shared.auth.UserAccessPolicy;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** DB 읽기, HTTP, 잠금 뒤 최신 상태 검증을 서로 다른 경계에서 실행한다. */
@Service
@RequiredArgsConstructor
public class ConnectorExecutionCurrent {
    private final PurchaseOrigins origins;
    private final FinalPurchaseGate finalPurchase;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConnectorActionRepository actions;
    private final ConnectorActionExecutionRepository contents;
    private final FinancialDigest digest;
    private final ConnectorConnectionRepository connections;
    private final ConnectorBindingRepository bindings;
    private final AgentExecutionRepository executions;
    private final UserAccessPolicy access;
    private final ProactiveCheckGuard proactive;
    private final TextCipher cipher;
    private final HermesConnectorClient hermes;
    private final ConnectorExecutionGuard guard;
    private final PlatformTransactionManager transactionManager;


    public ConnectorExecutionReadContext readContext(UUID publicId) {
        requireNoTransaction();
        var read = new TransactionTemplate(transactionManager);
        read.setReadOnly(true);
        try {
            return read.execute(status -> {
                var action = actions.findByPublicId(publicId).orElseThrow(ConnectorExecutionCurrent::rejected);
                var row = contents.findById(action.id()).orElseThrow(ConnectorExecutionCurrent::rejected);
                return context(action, row);
            });
        } catch (RuntimeException ignored) {
            throw rejected();
        }
    }


    public ConnectorExecutionCatalog readCatalog(ConnectorExecutionReadContext context) {
        requireNoTransaction();
        try {
            var manifest = ConnectorManifests.find(hermes, context.connectorId())
                .orElseThrow(ConnectorExecutionCurrent::rejected);
            var policies = new LinkedHashMap<String, ToolPolicy>();
            manifest.tools()
                .forEach(t -> policies.put(
                    t.name(),
                    ConnectorToolPolicies.find(manifest, t.name())
                        .orElseThrow(ConnectorExecutionCurrent::rejected)));
            return new ConnectorExecutionCatalog(
                manifest.id(),
                manifest.mcpServer(),
                guard.read(manifest),
                policies,
                manifest.fields().stream()
                    .filter(f -> !f.secret())
                    .map(f -> f.key())
                    .collect(Collectors.toSet()));
        } catch (RuntimeException ignored) {
            throw rejected();
        }
    }


    public ConnectorExecutionSnapshot validateLocked(
        ConnectorExecutionReadContext expected,
        ConnectorExecutionCatalog catalog,
        ConnectorAction action,
        ConnectorActionExecution row) {
        require(TransactionSynchronizationManager.isActualTransactionActive());
        try {
            // 승인·ticket 발급·claim 모두 암호화된 금융 snapshot만 실행한다.
            require(row.contentKeyId() != null && action.argsKeyId() != null);
            var latest = context(action, row);
            require(expected.equals(latest));
            require(catalog.connectorId().equals(latest.connectorId())
                && catalog.mcpServer().equals(latest.mcpServer())
                && catalog.guard().protocol().equals(row.protocol())
                && HermesToolName.of(catalog.mcpServer(), action.toolName()).equals(action.hermesTool()));
            ToolPolicy policy = catalog.toolPolicies().get(action.toolName());
            // 주문서 준비 선언의 도구는 PURCHASE 다. 승인 줄과 선언이 같은 위험도여야 한다(ADR-20261113 / purchase-checkout).
            ToolRisk risk = catalog.guard().checkout() ? ToolRisk.PURCHASE : ToolRisk.FINANCIAL;
            require(policy != null
                && policy.risk() == risk
                && policy.approval() == ToolApproval.ALWAYS
                && action.risk() == risk
                && action.approvalMode() == ToolApproval.ALWAYS);
            var opened = ConnectorExecutionSnapshot.open(action, row, cipher, digest);
            // 다시 누르기 증거가 있으면 ticket 발급과 claim 이 모두 그 증거를 기준으로 본다(docs/features/connectors/payment-handoff/design.md 의 「다시 누르기와 다시 열기(REQ2, REQ3)」)
            var snapshot = ConnectorExecutionSnapshot.openResubmit(action, row, cipher).map(opened::withPayment).orElse(opened);
            String operation = catalog.guard().operations().get(action.toolName());
            require(operation != null
                && operation.equals(snapshot.operation())
                && catalog.guard().kind(action.toolName()).equals(snapshot.kind()));
            if (snapshot.payment().isPresent()) {
                finalPurchase.requireAvailable(action);
            }
            snapshot.validateConsents(catalog.guard().consentArgs());
            require(catalog.guard().scopeFields().stream()
                .allMatch(f -> catalog.publicFieldNames().contains(f.field())));
            snapshot.validateDeclaredScope(
                JSON.writeValueAsString(catalog.guard().scopeFields()), latest.publicFields());
            return snapshot;
        } catch (RuntimeException ignored) {
            throw rejected();
        }
    }


    private ConnectorExecutionReadContext context(ConnectorAction action, ConnectorActionExecution row) {
        var connection = connections.findById(row.connectionId()).orElseThrow(ConnectorExecutionCurrent::rejected);
        var binding = bindings.findById(row.bindingId()).orElseThrow(ConnectorExecutionCurrent::rejected);
        var agent = binding.agent();
        require(access.allowed(action.userId())
            && agent.enabled()
            && connection.status() == ConnectionStatus.READY
            && binding.status() == BindingStatus.READY
            && binding.desiredEnabled());
        require(Objects.equals(action.id(), row.actionId())
            && Objects.equals(action.userId(), connection.userId())
            && Objects.equals(action.agentId(), agent.id())
            && Objects.equals(agent.ownerUserId(), action.userId())
            && Objects.equals(binding.connection().id(), connection.id())
            && Objects.equals(action.connectorId(), connection.connectorId())
            && Objects.equals(connection.updatedAt(), row.connectionUpdatedAt())
            && Objects.equals(binding.updatedAt(), row.bindingUpdatedAt()));
        var origin = executions.findById(action.originExecutionId()).orElseThrow(ConnectorExecutionCurrent::rejected);
        require(Objects.equals(origin.userId(), action.userId()) && Objects.equals(origin.agentId(), action.agentId()));
        if (action.risk() == ToolRisk.PURCHASE) {
            require(origins.allows(action.userId(), origin.id(), action.conversationId()));
        }
        require(proactive.checkOf(origin).map(check -> check.writesAllowed()).orElse(true));
        return new ConnectorExecutionReadContext(
            action.publicId(),
            action.id(),
            action.userId(),
            action.agentId(),
            action.originExecutionId(),
            connection.id(),
            binding.id(),
            agent.hermesProfile(),
            action.connectorId(),
            action.toolName(),
            action.hermesTool(),
            binding.mcpServer(),
            row.protocol(),
            connection.updatedAt(),
            binding.updatedAt(),
            connection.fields().values());
    }


    static void requireNoTransaction() {
        require(!TransactionSynchronizationManager.isActualTransactionActive());
    }


    static void require(boolean condition) {
        if (!condition) {
            throw rejected();
        }
    }


    static ApiException rejected() {
        return new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, "financial execution unavailable");
    }
}
