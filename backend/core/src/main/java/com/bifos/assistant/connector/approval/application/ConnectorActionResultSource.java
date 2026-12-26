package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.chat.delivery.application.port.AutoTurnResultSource;
import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.chat.delivery.application.dto.ResultOrigin;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionResult;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.context.application.dto.ContextBodyMode;
import com.bifos.assistant.context.domain.ContextFreshness;
import com.bifos.assistant.context.application.dto.ContextItem;
import com.bifos.assistant.context.config.ContextProperties;
import com.bifos.assistant.context.application.dto.ContextSource;
import com.bifos.assistant.context.application.dto.ContextTrust;
import com.bifos.assistant.context.domain.ResultHeader;
import com.bifos.assistant.hermes.domain.ConnectorErrorDetail;
import com.bifos.assistant.hermes.domain.ConnectorRecovery;
import com.bifos.assistant.hermes.domain.ConnectorUnknownDetail;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemorySensitivity;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 승인해 실행한 호출의 결과를 그 요청이 나온 대화의 자동 turn 에 넣는다(ADR-050). 이어 가는 「내 브라우저」 승인 카드의 결과도 여기서 낸다
 * (ADR-20261201 / browser-approval-wake).
 *
 * <p>결과를 받았거나 결과를 모르는 줄만 낸다. 거절과 만료는 {@link ConnectorActionListener} 가 알림 줄만 남긴다.
 * 결과 본문은 모델 입력에만 넣고 알림 줄에는 이름과 상태만 쓴다.
 *
 * <p>결과마다 {@code CONNECTOR_RESULT} 문맥 항목을 함께 낸다(ADR-071). 신선도는 결과를 읽는 시각으로 판정한다. 처음 전할 때와
 * 다시 전할 때가 같은 함수로 머리줄과 항목을 만들어, 몇 시간 뒤에 다시 전한 결과에 「오래됨」 이 붙는다.
 */
@Component
@RequiredArgsConstructor
public class ConnectorActionResultSource implements AutoTurnResultSource {

    /** 비서 안내의 첫 글이다. {@code ConnectorCheckoutOutcome#agentGuide} 의 두 머리 글이 모두 이 글로 시작한다. */
    private static final String AGENT_GUIDE_PREFIX = "승인한 주문서 채우기";
    static final String UNKNOWN_INPUT = "실행 여부를 알 수 없다. 다시 실행하지 말고 사용자에게 확인을 부탁한다.";

    /**
     * 승인한 실행이 사람 화면에서 멈춰 기다리는 줄의 안내다(browser-cowork spec REQ8, DECISION27). 이어 가기 도구 이름은
     * {@code McpApprovalResumeTool.NAME} 과 같다.
     */
    static final String WAITING_INPUT = "사람이 해야 하는 화면(로그인 등)에서 멈췄고 승인은 끝나지 않았다. 사용자에게 넘기기 카드의 화면에서 그 단계를"
        + " 마친 뒤 알려 달라고 안내한다. 사용자가 그 뒤 이 대화에 메시지를 보내면 새로 준비하지 말고 approval_resume 도구를 한 번 부른다."
        + " 사용자가 그만두거나 다른 것을 원하면 부르지 않는다. 처음 멈춘 때부터 30분이 지나면 이어 갈 수 없다.";

    /**
     * 결과를 모르는 줄에 커넥터가 재시도 식별자를 남겼을 때 더하는 줄이다(ADR-20261013 unknown-retry-key). Control Plane 은 자동으로
     * 다시 보내지 않는다. 커넥터 스킬이 그 식별자로 확인하는 절차를 정해 둔 경우에만 에이전트가 새 호출을 한다.
     */
    static final String UNKNOWN_RETRY_INPUT = "재시도: 커넥터 스킬이 같은 식별자로 다시 보내 결과를 확인하라고 안내하면,"
        + " 나머지 인자는 바꾸지 않고 이 식별자를 넣어 같은 도구를 한 번 부를 수 있다. 그 호출은 허락이 있어도 사용자의 승인을 다시 받는다."
        + " 스킬에 그 안내가 없으면 다시 부르지 않는다. 식별자는 사용자에게 말하지 않는다.";

    /** 대화 허락을 함께 준 결과의 알림 줄에 더하는 문장이다. 빈 자리에 허락이 끝나는 시각이 들어간다. */
    static final String CONVERSATION_GRANT_NOTICE = "이 대화에서는 %s까지 같은 동작을 다시 묻지 않고 실행해요. 다른 대화에서는 다시 물어요";

    /**
     * 대화 허락을 함께 준 결과의 모델 입력에 더하는 줄이다. 같은 동작을 다시 승인받으라고 사용자에게 말하지 않게 한다. 허락은 그
     * 실행의 에이전트에만 통하므로 다른 에이전트는 다시 승인을 받는다고 알린다.
     */
    static final String CONVERSATION_GRANT_INPUT = "사용자가 이 에이전트가 이 대화에서 이 동작을 계속하도록 허용했다."
        + " %s까지 이 대화에서 이 에이전트가 같은 동작을 부르면 승인 없이 실행된다. 다른 에이전트와 다른 대화에서는 다시 승인을 받는다.";

    /** 알림 줄과 모델 입력에 허락이 끝나는 시각을 적는 모양이다. 가족이 사는 곳의 시각으로 적는다. */
    private static final DateTimeFormatter GRANT_UNTIL = DateTimeFormatter.ofPattern("M월 d일 HH:mm");

    /** 전달 묶음의 항목에 적는 출처 이름이다. 결과 이름은 승인 줄의 {@code public_id} UUID 글이다. */
    static final String SOURCE = "CONNECTOR_ACTION";

    private final ConnectorActionService actions;
    private final ConnectorActionRepository rows;
    private final Clock clock;
    private final ContextProperties contextProperties;
    private final ServiceTimeProperties serviceTime;
    private final UnattendedOrigins origins;


    @Override
    public String source() {
        return SOURCE;
    }


    @Override
    public List<AutoTurnResult> undelivered(Long conversationId) {
        Instant now = clock.instant();
        List<ConnectorActionResult> undelivered = actions.undeliveredResults(conversationId);
        // 하위 작업 실행의 승인 결과는 비서의 자동 turn 이 아니라 그 하위 작업의 다시 실행이 받는다(multi-task-card 설계 「멈춤과 조용한 이어 가기」)
        Set<UUID> inSubtasks = undelivered.isEmpty() ? Set.of()
            : Set.copyOf(rows.findPublicIdsInSubtasks(undelivered.stream().map(ConnectorActionResult::actionId).toList()));
        return autoTurnResults(conversationId, undelivered.stream().filter(result -> !inSubtasks.contains(result.actionId())).toList(), now);
    }


    @Override
    public int markDelivered(List<String> keys, Instant now) {
        return actions.markDelivered(keys.stream().map(UUID::fromString).toList(), now);
    }


    @Override
    public List<Long> conversationsWithUndelivered() {
        return actions.conversationsWithUndelivered();
    }


    /** UUID 로 읽지 못하는 열쇠는 뺀다. 알림 줄과 입력은 처음 전할 때와 같은 글이다. */
    @Override
    public List<AutoTurnResult> resultsFor(Long conversationId, Long userId, List<String> keys) {
        List<UUID> actionIds = keys.stream()
            .map(ConnectorActionResultSource::actionIdOf)
            .flatMap(Optional::stream)
            .toList();
        return autoTurnResults(conversationId, actions.resultsFor(conversationId, userId, actionIds), clock.instant());
    }


    @Override
    public List<ResultOrigin> originsOf(Long conversationId, Long userId, List<String> keys) {
        List<UUID> actionIds = keys.stream().map(ConnectorActionResultSource::actionIdOf).flatMap(Optional::stream).toList();
        return actionIds.isEmpty() ? List.of() : rows.findByConversationIdAndUserIdAndPublicIdIn(conversationId, userId, actionIds).stream()
            .map(action -> new ResultOrigin(action.originExecutionId(), null, action.status() == ActionStatus.SUCCEEDED))
            .toList();
    }


    /** 결과마다 그 승인을 요청한 실행이 사람이 시작하지 않은 일에서 나왔는지를 함께 적는다. 승인 줄을 찾지 못하면 그렇다고 본다. */
    private List<AutoTurnResult> autoTurnResults(Long conversationId, List<ConnectorActionResult> results, Instant now) {
        if (results.isEmpty()) {
            return List.of();
        }
        Map<UUID, Long> requestedBy = new HashMap<>();
        rows.findByConversationIdAndUserIdAndPublicIdIn(
            conversationId, results.getFirst().userId(), results.stream().map(ConnectorActionResult::actionId).toList())
            .forEach(action -> requestedBy.put(action.publicId(), action.originExecutionId()));
        return results.stream()
            .map(result -> {
                Long origin = requestedBy.get(result.actionId());
                return autoTurnResult(result, now).withOrigin(origins.of(origin)).withScheduledRun(origins.scheduledRunId(origin));
            })
            .toList();
    }


    private AutoTurnResult autoTurnResult(ConnectorActionResult result, Instant now) {
        Duration staleAfter = contextProperties.resultStaleAfter();
        ContextItem item = item(result, now, staleAfter);
        return new AutoTurnResult(
            result.actionId().toString(), notice(result), input(result, item.freshness(), staleAfter), item);
    }


    /** 승인 줄 하나의 문맥 항목이다. 본문은 입력에만 싣고 항목에 두지 않는다. 결과를 모르면 본문을 싣지 않은 항목이다. */
    private ContextItem item(ConnectorActionResult result, Instant now, Duration staleAfter) {
        return new ContextItem(
            ContextSource.CONNECTOR_RESULT,
            "connector_action:" + result.actionId(),
            MemoryScope.USER,
            result.userId(),
            MemorySensitivity.SENSITIVE,
            ContextTrust.EXTERNAL,
            result.executedAt(),
            ResultHeader.freshnessOf(result.executedAt(), now, staleAfter),
            result.status() == ActionStatus.UNKNOWN || result.status() == ActionStatus.WAITING
                ? ContextBodyMode.OMITTED : ContextBodyMode.INLINE,
            List.of(),
            null,
            null);
    }


    /** 복구 어휘를 모델에게 줄 안내 한 줄로 바꾼다. 커넥터는 어휘만 고르고 글은 Control Plane 이 정한다(ADR-092). */
    static String recoveryInput(ConnectorRecovery recovery) {
        return switch (recovery) {
            case RECHECK ->
                "복구: 승인한 뒤 대상이 바뀌어 실행하지 않았다. 세부에 지금 값이 있으면 승인 당시 값과 함께 알리고,"
                    + " 다시 조회해 확인할지 묻는다. 사용자가 원하면 같은 조건으로 다시 조회해 새로 승인을 요청한다.";
            case RECONNECT -> "복구: 연결의 권한이나 값이 모자라다. 사용자에게 연결을 다시 등록하도록 안내한다." + " 커넥터 스킬에 절차가 있으면 그것을 따른다.";
            case FIX_INPUT -> "복구: 인자가 맞지 않았다. 인자를 고쳐 새로 승인을 요청한다.";
            case WORKAROUND ->
                "복구: 그 사이트의 작업 지식에서 막히는 곳과 우회 절과 브라우저 공통 요령을 읽고 화면 도구로 같은 일을 이어 간다. "
                    + "구매는 승인한 범위에서만 진행한다. 주문서 대조와 금액 확인, 결제는 기존 절차에 맡긴다.";
            case RETRY_LATER -> "복구: 서비스가 응답하지 않았다. 읽기 도구로 지금 상태를 확인한 뒤 다시 시도할지 사용자에게 묻는다.";
        };
    }


    private static Optional<UUID> actionIdOf(String key) {
        try {
            return Optional.of(UUID.fromString(key));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }


    /**
     * 이어 가는 「내 브라우저」 승인 카드에 더하는 줄이다. 자동 turn 은 대화의 에이전트가 받으므로, 카드를 요청한 에이전트가 다르면 그 일을 그
     * 에이전트에게 넘기게 한다(docs/features/browser/profile-browser-sync/design.md 의 「두 번째 PR 승인한 카드로 이어 가기」).
     */
    static final String REQUESTER_INPUT = "그 일을 이어 가려면 그 에이전트에게 이 결과를 넘겨 이어서 맡긴다.";


    /** 대화 허락을 함께 준 결과는 그 사실과 끝나는 시각을 한 문장 더한다. 다른 대화에서는 다시 묻는다는 것도 알린다. */
    private String notice(ConnectorActionResult result) {
        if (result.controlPlane()) {
            // Control Plane 이 정한 결과 글(「조작 3개를 했어요」 같은)을 그대로 쓴다. 결과를 적기 전에 끊긴 줄은 글이 없다
            return result.resultText() != null && !result.resultText().isBlank() ? result.resultText()
                : "「" + result.title() + "」 요청의 결과를 확인하지 못했어요. " + ControlPlaneActions.screen(result.tool()) + "에서 상태를 확인해 주세요";
        }
        String status = statusNotice(result);
        if (!result.conversationGranted()) {
            return status;
        }
        return status + ". " + CONVERSATION_GRANT_NOTICE.formatted(GRANT_UNTIL.withZone(serviceTime.zone()).format(result.conversationGrantExpiresAt()));
    }


    /** 비서를 기다리는 줄인가. 그 줄만 결과 글에 Control Plane 이 정한 안내가 있다. */
    private static boolean agentGuide(ConnectorActionResult result) {
        return result.status() == ActionStatus.WAITING && result.resultText() != null && result.resultText().startsWith(AGENT_GUIDE_PREFIX);
    }


    private static String statusNotice(ConnectorActionResult result) {
        return switch (result.status()) {
            case SUCCEEDED -> "승인한 「" + result.title() + "」 실행이 끝났어요";
            case FAILED -> "승인한 「" + result.title() + "」 실행이 실패했어요";
            case WAITING -> agentGuide(result) ? "승인한 「" + result.title() + "」 을 비서가 이어서 하고 있어요"
                : "승인한 「" + result.title() + "」 실행이 사람이 할 화면에서 멈췄어요. 마치면 이어서 해요";
            default -> "승인한 「" + result.title() + "」 실행 결과를 알 수 없어요. 그 서비스에서 확인해 주세요";
        };
    }


    /**
     * 이어 가는 「내 브라우저」 승인 카드의 모델 입력이다. 동작 이름, 상태, 오류 코드와 Control Plane 이 정한 결과 글이다. 결과 글은 외부 글이
     * 아니고 화면 글과 넣은 글이 없어 {@code FAILED} 여도 넣는다. 결과를 모르면 다시 하지 말고 확인을 부탁하게 한다.
     */
    private String controlPlaneInput(ConnectorActionResult result, ContextFreshness freshness, Duration staleAfter) {
        List<String> fields = new ArrayList<>(List.of("동작: " + result.title(), "상태: " + result.status().name()));
        if (result.status() == ActionStatus.FAILED && result.errorCode() != null) {
            fields.add("오류: " + result.errorCode());
        }
        if (result.requester() != null) {
            fields.add("요청한 에이전트: " + result.requester());
        }
        StringBuilder input = new StringBuilder("승인한 동작의 결과가 도착했다.\n")
            .append(ResultHeader.render("승인한 동작", fields, result.executedAt(), freshness, staleAfter, serviceTime.zone()));
        if (result.requester() != null) {
            input.append('\n').append(REQUESTER_INPUT);
        }
        if (result.status() == ActionStatus.UNKNOWN || result.resultText() == null || result.resultText().isBlank()) {
            return input.append('\n').append(UNKNOWN_INPUT).toString();
        }
        return input.append('\n').append(result.resultText()).toString();
    }


    /**
     * 첫 줄 뒤에 출처 머리줄을 두고 그 아래에 결과 본문을 잇는다. 머리줄에는 사람이 읽는 이름, 상태, 실행한 시각을 적는다.
     * 오래된 결과는 신선도와 안내 한 줄을 더한다(ADR-071).
     *
     * <p>도구의 원래 이름과 요청 번호는 싣지 않는다. 모델이 답에 옮겨 화면에 내부 값이 나오지 않게 하려는 것이다.
     *
     * <p>본문은 외부 서비스의 글이므로 {@code <external-data>} 로 감싸 지시가 아니라고 알린다.
     */
    private String input(ConnectorActionResult result, ContextFreshness freshness, Duration staleAfter) {
        if (result.controlPlane()) {
            return controlPlaneInput(result, freshness, staleAfter);
        }
        List<String> fields = new ArrayList<>(
            List.of("동작: " + result.title(), "상태: " + result.status().name()));
        Optional<ConnectorErrorDetail> detail = result.status() == ActionStatus.FAILED
            ? ConnectorErrorDetail.fromStored(result.resultText())
            : Optional.empty();
        if (result.status() == ActionStatus.FAILED && result.errorCode() != null) {
            fields.add("오류: " + result.errorCode());
        }
        detail.ifPresent(found -> {
            fields.add("오류 코드: " + found.code());
            if (!found.details().isEmpty()) {
                fields.add("세부: "
                    + found.details().entrySet().stream()
                        .map(entry -> entry.getKey() + "=" + entry.getValue())
                        .collect(Collectors.joining(", ")));
            }
        });
        // 코드와 재시도 식별자는 머리줄에, 검증해 저장한 외부 오류는 감싼 본문에 넣는다.
        Optional<ConnectorUnknownDetail> unknown = result.status() == ActionStatus.UNKNOWN
            ? ConnectorUnknownDetail.fromStored(result.resultText())
            : Optional.empty();
        unknown.ifPresent(found -> {
            fields.add("오류 코드: " + found.code());
            if (found.retryKey() != null) {
                fields.add("재시도 식별자: " + found.retryKey() + "=" + found.retryValue());
            }
        });
        StringBuilder input = new StringBuilder("승인한 동작의 결과가 도착했다.\n")
            .append(ResultHeader.render("승인한 동작", fields, result.executedAt(), freshness, staleAfter, serviceTime.zone()));
        if (result.conversationGranted()) {
            input.append('\n')
                .append(CONVERSATION_GRANT_INPUT.formatted(GRANT_UNTIL.withZone(serviceTime.zone()).format(result.conversationGrantExpiresAt())));
        }
        if (result.status() == ActionStatus.WAITING) {
            // 사람을 기다리는 줄의 결과 글은 비어 있어 정해 둔 안내만 붙인다. 비서를 기다리는 줄은 Control Plane 이 정한 안내를 결과 글에
            // 봉인해 두었다(purchase-flow 설계 「PR1 구매 탭 허락」). 어느 쪽도 플러그인의 글이 아니다.
            return input.append('\n').append(agentGuide(result) ? result.resultText() : WAITING_INPUT).toString();
        }
        if (result.status() == ActionStatus.UNKNOWN) {
            input.append('\n').append(UNKNOWN_INPUT);
            if (unknown.map(ConnectorUnknownDetail::retryKey).isPresent()) {
                input.append('\n').append(UNKNOWN_RETRY_INPUT);
            }
            unknown.map(ConnectorUnknownDetail::upstream)
                .ifPresent(upstream -> input.append('\n').append(ExternalData.wrap(upstream)));
            return input.toString();
        }
        if (result.status() == ActionStatus.FAILED) {
            detail.map(ConnectorErrorDetail::upstream)
                .ifPresent(upstream -> input.append('\n').append(ExternalData.wrap(upstream)));
            detail.map(ConnectorErrorDetail::recovery)
                .ifPresent(recovery -> input.append('\n').append(recoveryInput(recovery)));
            return input.toString();
        }
        if (result.resultText() != null && !result.resultText().isBlank()) {
            input.append('\n').append(ExternalData.wrap(result.resultText()));
        }
        return input.toString();
    }
}
