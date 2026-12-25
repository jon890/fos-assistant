package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.connector.financial.application.PurchaseOrigins;
import com.bifos.assistant.connector.action.application.ConnectorActionSignals;
import com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot;
import com.bifos.assistant.connector.financial.application.dto.ConnectorExecutionReadContext;
import com.bifos.assistant.connector.approval.application.port.OfferApprovals;
import com.bifos.assistant.connector.action.application.ConnectorWorkLogs;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.hermes.domain.ConnectorErrorDetail;
import com.bifos.assistant.hermes.domain.ConnectorRecovery;
import com.bifos.assistant.connector.financial.application.ConnectorFinancialConflicts;
import com.bifos.assistant.connector.financial.application.ConnectorFinancialGate;
import com.bifos.assistant.connector.financial.application.FinancialDigest;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.domain.ConnectorToolPolicies;
import com.bifos.assistant.connector.connection.config.ConnectorPolicyProperties;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionGuard;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.approval.application.dto.FinancialPrepareStage;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionKey;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.action.infra.ConnectorActionExecutionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.orchestration.trace.application.SessionOwnerResolver;
import com.bifos.assistant.proactive.check.application.port.CheckNotificationPolicy;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.UserAccessPolicy;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import tools.jackson.databind.node.ObjectNode;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 정책 판정이 준비 도구 호출을 넘기는 금융 준비·저장 규칙이다. 실행 도구를 직접 부른 호출의 금융 차단은 그대로 둔다.
 *
 * <p>같은 의도 차단을 빼면 거절은 사용자와 모델에게 어느 검사에 걸렸는지 밝히지 않는다. 운영 로그에는 고정 단계 코드({@link FinancialPrepareStage})만 남긴다.
 */
@Component
@RequiredArgsConstructor
class ConnectorFinancialProducer {
    /**
     * 승인 카드를 만든 준비 호출의 답이다. Hermes 는 막힌 호출의 글을 {@code {"error": ...}} 로 모델에게 주므로,
     * 모델이 주문 거절로 읽지 않게 오류가 아니라 승인 대기라는 것을 글 첫머리에 밝힌다. 그 글이 외부 데이터 표시 안에 들어가도
     * 판정임을 알아보도록 {@link ConnectorApprovalReply#PENDING_MARKER} 로 시작한다.
     */
    static final String APPROVAL_PENDING_MESSAGE = ConnectorApprovalReply.PENDING_MARKER + " 오류가 아니다. 승인 카드를 만들었고 사용자의 승인을 기다린다. "
        + "아직 주문을 보내지 않았다. 사용자에게 승인 카드에서 내용을 확인하고 승인해 달라고 알린다. "
        + "승인하면 준비한 내용 그대로 한 번 실행된다. 같은 요청을 다시 부르지 않는다.";
    /** 대화 없는 실행이 만든 승인 줄의 답이다. 카드와 알림이 없으므로 승인 대기 표시를 붙이지 않는다. */
    static final ToolFailureText APPROVAL_WITHOUT_CONVERSATION_MESSAGE = ToolFailureText.askUser("이 주문은 사용자의 승인이 필요하다. 이 실행은 대화가 없어 승인받을 화면이 없으므로 "
        + "실행되지 않는다. 같은 요청을 다시 부르지 않는다.");
    /** 같은 호출이 다시 왔는데 그 승인 줄이 이미 승인 대기를 벗어났을 때의 답이다. 실행 여부를 단정하지 않는다. */
    static final ToolFailureText APPROVAL_SETTLED_MESSAGE = ToolFailureText.askUser("이 요청의 승인 카드는 이미 처리됐다. 승인 대기가 아니다. "
        + "같은 요청을 다시 부르지 말고 사용자에게 승인 카드와 그 서비스의 주문 내역을 확인해 달라고 안내한다.");
    /**
     * 정책 요청을 받아 승인 줄을 저장하기까지의 기한이다. fos-ctx 는 이 판정을 25초 기다린다. 그 전에 그만두어, 비서가 답을 받지 못했는데
     * 승인 카드가 뒤늦게 뜨는 일을 막는다.
     */
    static final Duration PREPARE_DEADLINE = Duration.ofSeconds(22);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final SessionOwnerResolver owners;
    private final ConnectorBindingRepository bindings;
    private final ConnectorActionRepository actions;
    private final ConnectorActionExecutionRepository contents;
    private final AppUserRepository users;
    private final UserAccessPolicy access;
    private final ProactiveCheckGuard proactive;
    private final PurchaseOrigins origins;
    private final ConnectorExecutionGuard guard;
    private final ConnectorFinancialConflicts conflicts;
    private final ConnectorFinancialGate gate;
    private final FinancialDigest digest;
    private final TextCipher cipher;
    private final ConnectorActionBodies bodies;
    private final ConnectorManifests connectorManifests;
    private final HermesConnectorClient hermes;
    private final LiveProperties<ConnectorPolicyProperties> properties;
    private final ConnectorActionSignals signals;
    private final NotificationService notifications;
    private final ConversationNotices conversations;
    private final CheckNotificationPolicy checkNotifications;
    private final DecisionFeedbackRecorder feedback;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;
    private final OfferApprovals offers;
    private final ConnectorWorkLogs workLogs;
    private final ConnectorApprovalBrowser browsers;
    private final ConnectorFinancialApproval approval;


    ConnectorPolicyAnswer request(String profileName, String rootSessionId, String sessionId,
        String toolCallId, String hermesTool, String toolName, String argsJson, Duration waited) {
        return request(ConnectorActionKey.of(profileName, rootSessionId, sessionId, toolCallId).value(),
            () -> owners.resolve(profileName, rootSessionId, sessionId), profileName, hermesTool, toolName, argsJson,
            null, null, ignored -> {
            }, waited);
    }


    /**
     * 준비를 부른 실행을 Hermes session 대신 {@code origin} 으로 찾는 입구다. 상품 고르기 카드의 판매처 단추가 카드를 띄운 실행으로
     * 준비를 부른다(docs/features/connectors/purchase-flow/design.md 의 「PR3 상품 고르기 카드」). 주인, 바인딩과 연결의 상태, 살펴보기 쓰기
     * 허용, 금융 보호 확인은 Hermes 호출과 같게 다시 본다.
     *
     * @param key 승인 줄의 중복 키. 소문자 16진수 64자
     * @param waited 요청을 받은 뒤 여기까지 걸린 시간. {@link #PREPARE_DEADLINE} 에서 뺀다
     */
    ConnectorPolicyAnswer request(String key, Supplier<AgentExecution> origin, String profileName, String hermesTool, String toolName,
        String argsJson, OfferApprovals.Selected offer, CurrentUser user, Consumer<Runnable> onStarted, Duration waited) {
        Instant deadline = clock.instant().plus(PREPARE_DEADLINE).minus(waited);
        require(!TransactionSynchronizationManager.isActualTransactionActive(), FinancialPrepareStage.TRANSACTION);
        // 금융 snapshot은 평문으로 저장하지 않는다. 데이터 key가 꺼져 있으면 준비 HTTP 전에 거절한다.
        require(cipher.enabled(), FinancialPrepareStage.CIPHER);
        at(FinancialPrepareStage.GATE, gate::requireOpen);
        // 금융 줄의 인자 해시도 keyed hash 로 적는다. 판단 피드백의 version 도 이 값을 복사한다.
        String hash = digest.of("args_json", argsJson);
        var recorded = actions.findByDedupeKey(key);
        if (recorded.isPresent()) {
            require(recorded.get().hermesTool().equals(hermesTool) && recorded.get().argsSha256().equals(hash), FinancialPrepareStage.REPLAY);
            return answer(recorded.get());
        }
        var read = new TransactionTemplate(transactionManager);
        read.setReadOnly(true);
        Context before = read.execute(status -> context(origin, profileName, hermesTool));
        var manifest = manifest(before.connector());
        var contract = at(FinancialPrepareStage.MANIFEST, () -> guard.read(manifest));
        require(manifest.schema() == 2 && before.server().equals(manifest.mcpServer())
            && HermesToolName.of(manifest.mcpServer(), toolName).equals(hermesTool)
            && contract.operations().containsKey(toolName), FinancialPrepareStage.MANIFEST);
        if (contract.checkout()) {
            require(origins.allows(before.user(), before.origin(), origin.get().conversationId()), FinancialPrepareStage.CHECK);
        }
        verified(hermes, manifest, before.profile(), before.binding(), before.connection(), before.connectionRevision());
        Map<String, String> scope = new LinkedHashMap<>();
        contract.scopeFields().forEach(field -> scope.put(field.arg(), before.fields().get(field.field())));
        // 허용 목록 밖의 계좌는 토스 읽기도 보내지 않는다.
        if (!contract.checkout()) {
            at(FinancialPrepareStage.ACCOUNTS, () -> gate.requireAccounts(before.user(), scope.values()));
        }
        // 앞에서 이미 기한을 넘겼으면 저장할 수 없는 준비를 보내지 않는다.
        require(!clock.instant().isAfter(deadline), FinancialPrepareStage.DEADLINE);
        // prepare는 재호출하지 않는다. DB 잠금과 연결을 놓은 뒤 읽기 전용 HTTP를 한 번 보낸다.
        var prepared = at(FinancialPrepareStage.PREPARE_HTTP, () -> hermes.prepare(profileName, before.connector(), hermesTool, argsJson));
        requirePrepared(prepared);
        JsonNode result = prepared.result();
        require(result != null && result.isObject()
            && result.propertyNames().equals(Set.of("v", "executionArgs", "summary"))
            && result.path("v").isInt() && result.path("v").intValue() == 1, FinancialPrepareStage.PREPARE_SHAPE);
        var fresh = manifest(before.connector());
        require(Objects.equals(manifest.executionGuardManifestSha256(), fresh.executionGuardManifestSha256()), FinancialPrepareStage.MANIFEST_CHANGED);
        verified(hermes, fresh, before.profile(), before.binding(), before.connection(), before.connectionRevision());
        String preparedArgs = JSON.writeValueAsString(result.get("executionArgs"));
        String summary = JSON.writeValueAsString(result.get("summary"));
        String scopeJson = JSON.writeValueAsString(scope);
        String operation = contract.operations().get(toolName);
        var snapshot = at(FinancialPrepareStage.SNAPSHOT, () -> {
            var candidate = ConnectorExecutionSnapshot.validate(argsJson, preparedArgs, summary, scopeJson, operation, contract.kind(toolName));
            candidate.validateConsents(contract.consentArgs());
            return candidate;
        });
        long preparedTotal = snapshot.expectedTotalKrw().orElse(-1);
        require(preparedTotal < 0 || preparedTotal == result.get("summary").get("expectedTotalKrw").longValue(),
            FinancialPrepareStage.PREPARE_SHAPE);
        JsonNode choice = offer == null ? null : JSON.readTree(offer.choice());
        long selectedTotal = choice == null ? preparedTotal : choice.get("total_krw").longValue();
        boolean raised = offer != null && preparedTotal > selectedTotal;
        if (offer != null) {
            require(preparedTotal >= 0 && before.binding().equals(offer.bindingId())
                && choice.get("url").equals(result.get("executionArgs").get("url"))
                && choice.get("options").equals(result.get("executionArgs").get("optionLabels")));
        }
        String executionArgs = offer == null || raised ? preparedArgs
            : JSON.writeValueAsString(((ObjectNode)JSON.readTree(preparedArgs)).put("expectedTotalKrw", selectedTotal));
        var tx = new TransactionTemplate(transactionManager);
        ConnectorAction saved = tx.execute(status -> {
            require(users.findByIdForUpdate(before.user()).isPresent(), FinancialPrepareStage.USER);
            require(before.equals(context(origin, profileName, hermesTool)), FinancialPrepareStage.CONTEXT_CHANGED);
            var duplicate = actions.findByDedupeKey(key);
            if (duplicate.isPresent()) {
                require(duplicate.get().hermesTool().equals(hermesTool) && duplicate.get().argsSha256().equals(hash), FinancialPrepareStage.REPLAY);
                return duplicate.get();
            }
            var owner = origin.get();
            if (contract.checkout()) {
                require(origins.allows(before.user(), owner.id(), owner.conversationId()), FinancialPrepareStage.CHECK);
            }
            // 조회 실패는 막는 줄이 있다는 뜻이 아니다. 같은 의도 차단의 답과 섞이지 않게 단계를 나눈다.
            var blocking = at(FinancialPrepareStage.CONFLICT_CHECK, () -> conflicts.blocking(
                snapshot.storedRequestKey(digest, before.user(), before.connector(), toolName), null));
            if (blocking.isPresent()) {
                throw new FinancialPrepareRejected(conflictStage(blocking.get(), owner.conversationId()));
            }
            at(FinancialPrepareStage.GATE, gate::requireOpen);
            var binding = bindings.findById(before.binding()).orElseThrow(() -> new FinancialPrepareRejected(FinancialPrepareStage.BINDING));
            Instant now = clock.instant();
            // 사용자 줄의 잠금을 기다린 시간까지 센다.
            require(!now.isAfter(deadline), FinancialPrepareStage.DEADLINE);
            var action = ConnectorAction.decided(binding.connection(), before.agent(), owner, hermesTool, toolName,
                new ToolPolicyDecision(ActionDecision.NEEDS_APPROVAL, null,
                    contract.checkout() ? ToolRisk.PURCHASE : ToolRisk.FINANCIAL, ToolApproval.ALWAYS),
                false, key, hash, now);
            action.awaitApproval(now.plus(properties.current().approvalTtl()));
            actions.saveAndFlush(action);
            bodies.sealArgs(action, argsJson);
            var row = ConnectorExecutionSnapshot.capture(action, binding, operation,
                JSON.writeValueAsString(contract.scopeFields()), executionArgs, summary, scopeJson, cipher, now, digest);
            require(row.contentKeyId() != null, FinancialPrepareStage.CONTENT_KEY);
            contents.saveAndFlush(row);
            if (offer != null) {
                require(Objects.equals(offer.conversationId(), owner.conversationId()) && offers.attach(before.user(), offer, action.id(), now));
                action.beginExecution(Instant.parse(choice.get("chosen_at").stringValue()));
                if (raised) {
                    var detail = new ConnectorErrorDetail("PURCHASE_AMOUNT_CHANGED",
                        Map.of("final_amount_krw", preparedTotal, "expected_total_krw", selectedTotal), ConnectorRecovery.RECHECK);
                    bodies.fail(action, ConnectorCheckoutOutcome.AMOUNT_CHANGED, detail.toStored(), now);
                    action.markDelivered(now);
                } else {
                    require(!browsers.held(BrowserTurnKeys.browser(owner)));
                    workLogs.recordApproved(action, ConnectorToolPolicies.find(fresh, toolName), executionArgs);
                    var context = new ConnectorExecutionReadContext(action.publicId(), action.id(), before.user(), before.agent(),
                        owner.id(), before.connection(), before.binding(), before.profile(), before.connector(), toolName,
                        hermesTool, before.server(), row.protocol(), before.connectionRevision(), before.bindingRevision(), before.fields());
                    var approvedSnapshot = ConnectorExecutionSnapshot.validate(
                        argsJson, executionArgs, summary, scopeJson, operation, contract.kind(toolName));
                    onStarted.accept(() -> approval.run(user, action.publicId(), context, fresh, approvedSnapshot, null, true));
                    feedback.record(FeedbackEntry.of(action.userId(), FeedbackSubjectType.CONNECTOR_ACTION, action.publicId(),
                        FeedbackEventType.APPROVED, FeedbackActor.USER, action.decidedAt()).conversation(action.conversationId())
                        .originExecution(owner.id()).version(action.argsSha256()));
                }
                signals.publishAfterCommit(List.of(action));
                return action;
            }
            if (action.conversationId() != null && checkNotifications.allows(owner)) {
                String title = ConnectorActionView.titleOf(ConnectorToolPolicies.find(manifest, toolName));
                conversations.publicIdOf(action.conversationId()).ifPresent(id -> notifications.notify(action.userId(),
                    NotificationKind.APPROVAL_REQUESTED, ConnectorActionSignals.APPROVAL_REQUESTED_TITLE,
                    NoticeBody.label("「" + title + "」"), new NotificationTarget(NotificationTargetType.CONVERSATION, id),
                    action.publicId()));
            }
            signals.publishAfterCommit(List.of(action));
            feedback.record(FeedbackEntry.of(action.userId(), FeedbackSubjectType.CONNECTOR_ACTION, action.publicId(),
                FeedbackEventType.SURFACED, FeedbackActor.AGENT, now).conversation(action.conversationId())
                .originExecution(action.originExecutionId()).version(action.argsSha256()));
            return action;
        });
        return answer(saved);
    }


    /**
     * 같은 의도를 막은 줄의 상태로 단계를 고른다. 승인 대기면 그 카드가 이 대화에 떠 있는지까지 가린다. 모델이 그 사실만 사용자에게
     * 알리고, 대화 기록으로 짐작하지 않게 한다.
     */
    static FinancialPrepareStage conflictStage(ConnectorAction blocking, Long conversationId) {
        if (blocking.status() != ActionStatus.PENDING) {
            return FinancialPrepareStage.CONFLICT;
        }
        if (blocking.conversationId() == null) {
            return FinancialPrepareStage.CONFLICT_PENDING_UNSEEN;
        }
        return conversationId != null && conversationId.equals(blocking.conversationId())
            ? FinancialPrepareStage.CONFLICT_PENDING : FinancialPrepareStage.CONFLICT_PENDING_ELSEWHERE;
    }


    private Context context(Supplier<AgentExecution> owner, String profile, String tool) {
        var origin = at(FinancialPrepareStage.SESSION, owner);
        var matches = bindings.findByAgentId(origin.agentId()).stream()
            .filter(binding -> tool.startsWith(HermesToolName.of(binding.mcpServer(), ""))).toList();
        require(matches.size() == 1, FinancialPrepareStage.BINDING);
        ConnectorBinding binding = matches.getFirst();
        var connection = binding.connection();
        var agent = binding.agent();
        require(access.allowed(origin.userId()) && agent.enabled()
            && Objects.equals(agent.ownerUserId(), origin.userId())
            && Objects.equals(connection.userId(), origin.userId()) && profile.equals(agent.hermesProfile()), FinancialPrepareStage.OWNER);
        require(binding.status() == BindingStatus.READY && binding.desiredEnabled() && !binding.restartRequired(),
            FinancialPrepareStage.BINDING_STATE);
        require(connection.status() == ConnectionStatus.READY, FinancialPrepareStage.CONNECTION_STATE);
        require(proactive.checkOf(origin).map(check -> check.writesAllowed()).orElse(true), FinancialPrepareStage.CHECK);
        return new Context(origin.id(), origin.userId(), agent.id(), binding.id(), connection.id(), profile,
            connection.connectorId(), binding.mcpServer(), connection.updatedAt(), binding.updatedAt(),
            Map.copyOf(connection.fields().values()));
    }


    private ConnectorManifest manifest(String connector) {
        return connectorManifests.find(connector).orElseThrow(() -> new FinancialPrepareRejected(FinancialPrepareStage.MANIFEST));
    }


    /** 상태의 verified는 권한이 아니다. 새 선언 및 DB revision과 일치하는지만 확인한다. */
    static void verified(HermesConnectorClient hermes, ConnectorManifest manifest, String profile,
        Long binding, Long connection, Instant revision) {
        var state = at(FinancialPrepareStage.CONNECTOR_STATE, () -> hermes.readConnector(profile, manifest.id()));
        require(state != null && profile.equals(state.profile()) && state.enabled() && state.configured()
            && state.policyHook() && !state.restartRequired() && HermesConnectorClient.MODE_BIND.equals(state.mode()),
            FinancialPrepareStage.CONNECTOR_STATE);
        var node = state.executionGuard();
        require(node != null && "verified".equals(node.path("state").asString())
            && ConnectorExecutionSnapshot.PROTOCOL.equals(node.path("protocol").asString()), FinancialPrepareStage.GUARD_STATE);
        require(binding.toString().equals(node.path("bindingId").asString())
            && connection.toString().equals(node.path("connectionId").asString())
            && revision.toString().equals(node.path("connectionUpdatedAt").asString()), FinancialPrepareStage.GUARD_REVISION);
        require(manifest.executionGuardManifestSha256() != null
            && manifest.executionGuardManifestSha256().matches("[0-9a-f]{64}")
            && manifest.executionGuardManifestSha256().equals(node.path("manifestSha256").asString()), FinancialPrepareStage.GUARD_MANIFEST);
    }


    /**
     * 준비 HTTP 가 성공했는지 본다. 준비 도구가 선언된 코드로 거절했으면 상품이나 주문의 상태라 그 코드와 복구 어휘를 실은 거절이고,
     * 그 밖의 실패는 {@link FinancialPrepareStage#PREPARE_HTTP} 다.
     */
    private static void requirePrepared(CallResult prepared) {
        if (prepared != null && !prepared.ok() && prepared.detail() != null) {
            throw new FinancialPrepareRejected(FinancialPrepareStage.PREPARE_TOOL, prepared.detail());
        }
        require(prepared != null && prepared.ok(), FinancialPrepareStage.PREPARE_HTTP);
    }


    static void require(boolean condition) {
        if (!condition) {
            throw rejected();
        }
    }


    private static void require(boolean condition, FinancialPrepareStage stage) {
        if (!condition) {
            throw new FinancialPrepareRejected(stage);
        }
    }


    /** 다른 객체가 던진 거절에 이 단계를 붙인다. */
    private static <T> T at(FinancialPrepareStage stage, Supplier<T> step) {
        try {
            return step.get();
        } catch (FinancialPrepareRejected ex) {
            throw ex;
        } catch (RuntimeException ex) {
            // 원래 예외의 메시지에는 원격 응답과 인자가 섞일 수 있어 cause 로도 싣지 않는다.
            throw new FinancialPrepareRejected(stage);
        }
    }


    private static void at(FinancialPrepareStage stage, Runnable step) {
        at(stage, () -> {
            step.run();
            return null;
        });
    }


    static ApiException rejected() {
        return new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, "financial preparation unavailable");
    }


    private static ConnectorPolicyAnswer answer(ConnectorAction action) {
        String pending = action.conversationId() == null ? APPROVAL_WITHOUT_CONVERSATION_MESSAGE.text() : APPROVAL_PENDING_MESSAGE;
        String message = action.status() == ActionStatus.PENDING ? pending : APPROVAL_SETTLED_MESSAGE.text();
        return new ConnectorPolicyAnswer(false, message, action.publicId());
    }


    private record Context(Long origin, Long user, Long agent, Long binding, Long connection, String profile,
        String connector, String server, Instant connectionRevision, Instant bindingRevision, Map<String, String> fields) {
    }
}
