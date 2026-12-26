package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.financial.application.ConnectorExecutionGuard;
import com.bifos.assistant.connector.financial.application.EvaluationSpendGuard;
import com.bifos.assistant.connector.approval.application.port.OfferApprovals;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.financial.domain.ConnectorExecutionSnapshot;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.ObjectNode;
import com.bifos.assistant.connector.financial.application.dto.ConnectorExecutionGuardContract;
import com.bifos.assistant.connector.approval.application.dto.FinancialPrepareStage;
import com.bifos.assistant.connector.approval.application.port.ProductOfferIntake;
import com.bifos.assistant.connector.connection.application.dto.ConnectorPolicyAnswer;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.hermes.domain.ConnectorErrorDetail;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorRecovery;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 정책 판정이 받은 금융 준비 도구 호출을 금융 준비로 넘긴다(ADR-20261013 / financial-order-opening).
 *
 * <p>일반 판정과 일반 승인 줄을 거치지 않는다. 실행 도구를 직접 부른 호출은 이 길로 오지 않고 정책 판정에서 {@code RISK_NOT_OPEN} 이다.
 * 금융 준비는 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorFinancialIntake {
    /**
     * 금융 준비를 거절한 답이다. 어느 검사에 걸렸는지 밝히지 않는다. 같은 주문의 요청이 있을 수 있다고 짐작하게 하지 않는다.
     * 그 짐작이 대화 기록에 남아 뒤의 다시 요청까지 막았다(2026-11-02 운영). 같은 의도의 줄이 있으면 아래 답들이 따로 밝힌다.
     */
    static final ToolFailureText FINANCIAL_UNAVAILABLE_MESSAGE = ToolFailureText.askUser("금융 요청을 준비하지 못했다. 승인 카드를 만들지 않았고 실행하지도 않았다. "
        + "이 turn 에서는 다시 부르지 않고 사용자에게 준비하지 못했다고 알린다. 사용자가 다시 요청하면 다시 불러도 된다.");
    /** 같은 의도의 승인 줄이 이 대화에서 승인을 기다린다. Control Plane 이 확인한 상태다. */
    static final String INTENT_PENDING_MESSAGE = ConnectorApprovalReply.PENDING_MARKER + " 오류가 아니다. 같은 주문의 승인 카드가 이 대화에 이미 떠 있고 "
        + "사용자의 승인을 기다린다. 새 카드는 만들지 않았다. 사용자에게 그 카드에서 내용을 확인하고 승인하거나 거절해 달라고 알린다. "
        + "같은 요청을 다시 부르지 않는다.";
    /** 같은 의도의 승인 줄이 다른 대화에서 승인을 기다린다. 이 대화에는 카드가 없으므로 승인 대기 표시를 붙이지 않는다. */
    static final ToolFailureText INTENT_PENDING_ELSEWHERE_MESSAGE = ToolFailureText.askUser("같은 주문의 승인 카드가 다른 대화에 이미 떠 있고 사용자의 승인을 기다린다. "
        + "이 대화에는 새 카드를 만들지 않았다. 사용자에게 알림에서 그 카드를 찾아 승인하거나 거절해 달라고 알린다. "
        + "그 카드를 거절하거나 기한이 지나면 다시 요청할 수 있다.");
    /** 같은 의도의 줄이 실행 중이거나 결과를 모른다. 다시 보내면 두 번 나갈 수 있어 새로 준비하지 않는다. */
    static final ToolFailureText INTENT_BUSY_MESSAGE = ToolFailureText.askUser("같은 주문이 이미 실행 중이거나 결과를 확인하는 중이라 새로 준비하지 않았다. 승인 카드를 만들지 않았다. "
        + "다시 부르지 말고 사용자에게 그 서비스의 주문 내역에서 주문 상태를 확인해 달라고 안내한다.");
    /**
     * 연결 상태 때문에 준비하지 못했다. 바인딩, 연결, Hermes 설치, 금융 보호 확인 가운데 어느 검사인지는 밝히지 않는다. 그 상태는
     * 사용자의 연결 화면에 보이고 연결 확인이 바인딩을 지금 선언으로 다시 설치해 풀 수 있다(ADR-20261013 / financial-order-opening 의
     * 2026-12-03 개정). 대시보드 일시 장애와 재시작 대기도 같은 단계로 와서 연결 확인으로 풀리지 않으므로 잠시 뒤 다시 요청하라는 안내를 붙인다.
     */
    static final ToolFailureText CONNECTION_NOT_READY_MESSAGE = ToolFailureText.askUser("연결 설정이 맞춰지지 않아 준비하지 못했다. "
        + "승인 카드를 만들지 않았고 실행하지도 않았다. 사용자에게 외부 서비스 연결 화면에서 그 서비스의 연결 확인을 눌러 달라고 안내한다. "
        + "사용자가 연결을 확인했다고 하면 다시 불러도 된다. 연결 확인 뒤에도 같으면 서비스가 잠시 준비 중일 수 있으니 잠시 뒤 다시 요청해 달라고 안내한다.");
    /** 연결 상태 단계다. 사용자가 연결 확인으로 풀 수 있어 {@link #CONNECTION_NOT_READY_MESSAGE} 로 답한다. */
    static final Set<FinancialPrepareStage> CONNECTION_STAGES = Set.of(FinancialPrepareStage.BINDING_STATE,
        FinancialPrepareStage.CONNECTION_STATE, FinancialPrepareStage.CONNECTOR_STATE, FinancialPrepareStage.GUARD_STATE,
        FinancialPrepareStage.GUARD_REVISION, FinancialPrepareStage.GUARD_MANIFEST);
    /** 준비 도구 인자를 읽는다. 중복 키와 뒤에 붙은 값은 거절한다. 서명한 글과 다른 값으로 읽히지 않게 한다. */
    private static final JsonMapper STRICT_JSON = JsonMapper.builder(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConnectorFinancialProducer producer;
    private final TaskKnowledgeTrail taskKnowledgeTrail;
    private final ConnectorExecutionGuard guard;
    private final ProactiveCheckGuard checks;
    private final ProductOfferIntake offers;
    private final ConnectorBindingRepository bindings;
    private final ConnectorManifests connectorManifests;
    private final PlatformTransactionManager transactionManager;


    /**
     * 같은 키로 이미 남은 줄을 금융 준비가 맡는가. 금융 줄은 준비 도구 호출이 만든 것이라 등록 이름과 인자 해시가 그 호출과 다르다.
     * 다시 금융 준비로 넘기면 금융 준비가 같은 키의 줄을 찾아 같은 승인 번호로 답한다.
     */
    static boolean owns(ConnectorAction recorded) {
        return EvaluationSpendGuard.spends(recorded);
    }


    /**
     * 같은 키의 금융 줄이 있거나 이 호출이 금융 준비 도구이면 금융 준비가 답한다. 그 밖의 호출은 빈 값이라 정책 판정이 이어서 판정한다.
     *
     * @param recorded 같은 키로 이미 남은 줄. {@link #owns} 가 참인 줄만 온다
     * @param confirmedTool 등록 이름과 맞는 것을 확인한 원래 도구 이름. 확인하지 못했으면 null
     * @param waited 정책 요청을 받은 뒤 여기까지 걸린 시간. 금융 준비의 기한에서 뺀다
     */
    Optional<ConnectorPolicyAnswer> intercept(Optional<ConnectorAction> recorded, Optional<ConnectorManifest> manifest,
        String confirmedTool, ConnectorBinding binding, AgentExecution origin, String profileName, String rootSessionId,
        String sessionId, String toolCallId, String argsJson, Duration waited) {
        if (recorded.isEmpty()) {
            // 상품 고르기 카드 도구는 카드를 만드는 쪽이 맡는다. 카드는 승인 줄이 아니라 같은 키의 금융 줄과 겹치지 않는다.
            var offer = offers.intercept(manifest, confirmedTool, binding, origin,
                new ProductOfferIntake.OfferCall(profileName, rootSessionId, sessionId, toolCallId,
                    HermesToolName.of(binding.mcpServer(), confirmedTool == null ? "" : confirmedTool), argsJson));
            if (offer.isPresent()) {
                return offer;
            }
        }
        if (recorded.isEmpty() && manifest.filter(value -> prepares(value, confirmedTool)).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(prepare(manifest, confirmedTool, binding, origin, profileName, rootSessionId, sessionId, toolCallId, argsJson, waited));
    }


    /** 커넥터가 금융 보호를 선언했고 이 호출이 그 준비 도구인가. 선언의 나머지 검증은 {@link #prepare} 가 한다. */
    private static boolean prepares(ConnectorManifest manifest, String confirmedTool) {
        JsonNode declared = manifest.executionGuard();
        return confirmedTool != null && declared != null && declared.isObject() && declared.path("prepare_tool").isString()
            && declared.path("prepare_tool").stringValue().equals(confirmedTool);
    }


    /**
     * 준비 도구 호출을 금융 준비로 넘긴다.
     *
     * <p>같은 키의 금융 줄이 있는데 이 호출이 준비 도구가 아니면 줄 없이 막는다. 보호 선언을 읽지 못하면 이 호출만 막는다. 그 커넥터의
     * 다른 도구는 막지 않는다. 살펴보기 트리 안의 호출은 쓰기를 허용한 살펴보기여도 넘기지 않는다. 사람이 보지 않는 실행이 외부 글에
     * 속아 주문 승인 요청을 쌓지 않게 한다.
     *
     * <p>인자는 정확히 {@code {v: 1, tool, args}} 이고, {@code tool} 은 그 플러그인의 보호 선언({@code operations})에 있는 실행 도구여야 한다.
     * 어느 동작과 종류를 열지는 플러그인 선언이 정하고 승인과 claim 이 지금 선언과 다시 대조한다(ADR-20261013 / financial-order-opening 의
     * 2026-12-04 개정).
     */
    private ConnectorPolicyAnswer prepare(Optional<ConnectorManifest> manifest, String confirmedTool, ConnectorBinding binding,
        AgentExecution origin, String profileName, String rootSessionId, String sessionId, String toolCallId, String argsJson, Duration waited) {
        if (manifest.isEmpty()) {
            return ConnectorPolicyService.blockedWithoutRecord("같은 키의 금융 줄이 있는데 커넥터 선언을 읽지 못했다");
        }
        if (!prepares(manifest.get(), confirmedTool)) {
            return ConnectorPolicyService.blockedWithoutRecord("같은 키의 금융 줄에 준비 도구가 아닌 호출이 왔다");
        }
        final ConnectorExecutionGuardContract contract;
        try {
            contract = guard.read(manifest.get());
        } catch (RuntimeException ex) {
            return ConnectorPolicyService.blockedWithoutRecord("금융 보호 선언을 읽지 못했다");
        }
        if (checks.checkOf(origin).isPresent()) {
            return ConnectorPolicyService.blockedWithoutRecord("살펴보기 트리에서 금융 준비 도구를 불렀다");
        }
        try {
            JsonNode input = STRICT_JSON.readTree(argsJson);
            boolean shaped = input != null && input.isObject() && input.propertyNames().equals(Set.of("v", "tool", "args"))
                && input.get("v").isInt() && input.get("v").intValue() == 1
                && input.get("tool").isString() && input.get("args").isObject();
            String tool = shaped ? input.get("tool").stringValue() : null;
            // 선언하지 않은 도구는 동작이 없다. 운영 선언에 없는 정정은 여기서 막힌다.
            String operation = tool == null ? null : contract.operations().get(tool);
            if (operation == null) {
                log.warn("금융 준비를 거절했다 stage=input kind=-");
                return new ConnectorPolicyAnswer(false, FINANCIAL_UNAVAILABLE_MESSAGE.text(), null);
            }
            return producer.request(profileName, rootSessionId, sessionId, toolCallId,
                HermesToolName.of(binding.mcpServer(), tool), tool, JSON.writeValueAsString(input.get("args")), waited);
        } catch (RuntimeException ex) {
            // 예외 메시지에는 원격 응답과 인자가 섞일 수 있어 단계 코드와 종류만 남긴다.
            log.warn("금융 준비를 거절했다 stage={} kind={}", stageOf(ex), ex.getClass().getSimpleName());
            return ConnectorPolicyAnswer.blocked(rejectedMessage(ex), rejectedNote(ex));
        }
    }


    /**
     * 거절의 답이다. 같은 의도의 줄이 막은 경우, 준비 도구가 선언된 코드로 거절한 경우, 연결 상태 때문인 경우만 그 사실을 밝히고
     * (ADR-20261013 / financial-order-opening), 나머지 검사는 숨긴다.
     */
    static String rejectedMessage(RuntimeException ex) {
        if (!(ex instanceof FinancialPrepareRejected rejected)) {
            return FINANCIAL_UNAVAILABLE_MESSAGE.text();
        }
        if (CONNECTION_STAGES.contains(rejected.stage())) {
            return CONNECTION_NOT_READY_MESSAGE.text();
        }
        return switch (rejected.stage()) {
            case CONFLICT_PENDING -> INTENT_PENDING_MESSAGE;
            case CONFLICT_PENDING_ELSEWHERE -> INTENT_PENDING_ELSEWHERE_MESSAGE.text();
            case CONFLICT -> INTENT_BUSY_MESSAGE.text();
            case PREPARE_TOOL -> rejected.declared().map(ConnectorFinancialIntake::declaredMessage)
                .orElse(FINANCIAL_UNAVAILABLE_MESSAGE).text();
            default -> FINANCIAL_UNAVAILABLE_MESSAGE.text();
        };
    }


    /**
     * 작업 과정의 막힌 줄에 관리자용으로 남길 까닭 요약이다. 모델에게 밝히는 것과 같은 범위로, 연결 상태 단계와 준비 도구의 선언된 거절
     * 코드만 적고 나머지 검사는 null 로 숨긴다.
     */
    static String rejectedNote(RuntimeException ex) {
        if (!(ex instanceof FinancialPrepareRejected rejected)) {
            return null;
        }
        if (CONNECTION_STAGES.contains(rejected.stage())) {
            return ConnectorPolicyAnswer.CONNECTION_NOTE;
        }
        return rejected.stage() == FinancialPrepareStage.PREPARE_TOOL
            ? rejected.declared().map(declared -> "준비 도구가 거절했다: " + declared.code()).orElse(null)
            : null;
    }


    /**
     * 준비 도구가 플러그인이 선언한 코드로 거절했을 때의 답이다. 코드는 대시보드가 {@code errors} 표로 거르고
     * {@link ConnectorErrorDetail} 이 모양을 본 값이라 외부 글이 아니다. 무엇을 할지는 플러그인 스킬의 그 코드 안내가 정한다.
     */
    static ToolFailureText declaredMessage(ConnectorErrorDetail declared) {
        var failure = new StringBuilder("준비 도구가 요청을 거절했다. 오류 코드: ").append(declared.code())
            .append(". 승인 카드를 만들지 않았고 실행하지도 않았다. 같은 인자로 다시 부르지 않는다.");
        if (!declared.details().isEmpty()) {
            failure.append(" 화면 정보: ").append(declared.details());
        }
        if (declared.recovery() != null) {
            failure.append('\n').append(recoveryLine(declared.recovery()));
        }
        return ToolFailureText.alternative(failure.toString(),
            declared.recovery() == ConnectorRecovery.WORKAROUND ? "작업 지식의 막히는 곳과 우회를 읽어 필요한 정보를 확인한다"
                : "작업 지식이나 플러그인 스킬에서 이 오류 코드의 안내를 찾아 따르고, 없으면 준비하지 못한 까닭을 사용자에게 알린다");
    }


    /** 복구 어휘를 준비 거절의 안내 한 줄로 바꾼다. 승인한 실행의 안내({@code ConnectorActionResultSource})와 달리 아직 승인 전이다. */
    static String recoveryLine(ConnectorRecovery recovery) {
        return switch (recovery) {
            case FIX_INPUT -> "복구: 인자가 대상과 맞지 않았다. 대상을 다시 읽어 인자를 고치고, 바꾼 값을 사용자에게 확인받은 뒤 다시 부른다.";
            case RECHECK -> "복구: 대상의 지금 상태가 요청과 맞지 않았다. 다시 조회해 지금 상태를 사용자에게 알리고 어떻게 할지 묻는다.";
            case RECONNECT -> "복구: 연결의 권한이나 로그인이 모자라다. 사용자에게 연결이나 로그인을 다시 확인해 달라고 안내한다.";
            case WORKAROUND -> ConnectorActionResultSource.recoveryInput(recovery)
                + " 준비가 거절된 구매는 화면에서 정보를 확인한 뒤 새 상품 고르기 카드에서 다시 선택받는다.";
            case RETRY_LATER -> "복구: 서비스가 잠시 응답하지 않았다. 잠시 뒤 다시 시도할지 사용자에게 묻는다.";
        };
    }


    /** 승인한 카드에서 검증한 인자로만 준비하고, 새로 시작한 승인 줄만 한 번 실행한다. */
    ConnectorPolicyAnswer open(CurrentUser user, AgentExecution caller, OfferApprovals.Selected offer) {
        var started = new AtomicReference<Runnable>();
        ConnectorPolicyAnswer answer;
        try {
            var read = new TransactionTemplate(transactionManager);
            read.setReadOnly(true);
            var binding = read.execute(status -> bindings.findById(offer.bindingId())
                .filter(found -> found.agent().id().equals(caller.agentId()))
                .map(found -> new Target(found.connection().connectorId(), found.mcpServer(), found.agent().hermesProfile()))
                .orElseThrow());
            var manifest = connectorManifests.find(binding.connectorId()).orElseThrow();
            var contract = guard.read(manifest);
            String tool = contract.operations().keySet().stream()
                .filter(name -> ConnectorExecutionSnapshot.CHECKOUT.equals(contract.kind(name)))
                .findFirst().orElseThrow();
            JsonNode choice = JSON.readTree(offer.choice());
            ObjectNode args = JSON.createObjectNode().put("url", choice.get("url").stringValue()).put("quantity", choice.get("quantity").intValue());
            args.set("options", choice.get("options"));
            answer = producer.request(Sha256.hex("v1-product-offer\n" + offer.publicId()), () -> caller, binding.profile(),
                HermesToolName.of(binding.mcpServer(), tool), tool, JSON.writeValueAsString(args), offer, user, started::set,
                Duration.ZERO);
            if (started.get() != null) {
                taskKnowledgeTrail.visitConnector(caller.id(), binding.connectorId());
            }
        } catch (RuntimeException ex) {
            log.warn("상품 고르기 카드로 주문을 시작하지 못했다 offerId={} stage={} kind={}", offer.publicId(),
                stageOf(ex), ex.getClass().getSimpleName());
            String message = rejectedMessage(ex);
            if (ex instanceof FinancialPrepareRejected rejected && rejected.declared().isPresent()) {
                message = "상품 고르기 카드에서 주문서 준비 단계가 거절됐다. " + message;
            }
            return ConnectorPolicyAnswer.blocked(message, rejectedNote(ex));
        }
        var run = started.get();
        if (run != null) {
            run.run();
        }
        return answer;
    }


    private record Target(String connectorId, String mcpServer, String profile) {
    }


    /** 준비가 붙인 단계 코드다. 단계 밖에서 던진 예외는 {@code unclassified} 다. */
    static String stageOf(RuntimeException ex) {
        return ex instanceof FinancialPrepareRejected rejected ? rejected.stage().code() : "unclassified";
    }

}
