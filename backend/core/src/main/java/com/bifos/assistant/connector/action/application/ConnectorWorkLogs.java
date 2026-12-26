package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ConnectorActionKey;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.connection.application.ConnectorSecretArgumentLookup;
import com.bifos.assistant.connector.connection.domain.ListedArguments;
import com.bifos.assistant.connector.connection.domain.ToolPolicy;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.orchestration.trace.application.RunWorkLogs;
import com.bifos.assistant.orchestration.trace.application.dto.PluginCallEnded;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.KoreanParticles;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.domain.WorkLogUnavailable;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 플러그인 쓰기와 보내기를 작업 기록에 남기고 결과를 채운다(ADR-20261203 / work-log, 설계 open-agent-tools 「쓰기 계약」).
 *
 * <p>카드 없이 허용한 호출은 판정의 줄 저장과 같은 트랜잭션에서 기록한다. 키는 {@code connector_action} 의 중복 키에
 * {@link WorkLogResults#HOOK_PREFIX} 를 붙인 것이고, 결과는 실행 기록 hook 의 도구 호출 끝({@link PluginCallEnded})이 채운다. 시간이 지났거나 연결이
 * 끊긴 호출은 실패가 아니라 결과 모름으로 채운다. 승인 카드로
 * 실행한 호출은 승인 줄 번호를 키로 실행 직전에 기록하고 실행 결과를 저장할 때 채운다.
 *
 * <p>요약은 인자를 읽지 않고 플러그인 이름과 선언한 도구 제목으로 만든다(설계 DECISION2). 원문은 ADR-047 의 가림을 거친 인자이고, 비밀 인자를
 * 선언한 도구는 값을 모두 가리고 칸 이름과 배열의 모양만 남긴다. 비밀 인자가 있는 플러그인인데 그 도구의 선언을 찾지 못하면 통째로 가린다(ADR-20261225 / plugin-secret-arguments).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorWorkLogs {

    /** 승인 카드로 실행한 줄의 키 앞붙임이다. 완료한 일이 승인한 일과 겹치는 작업 기록 줄을 가릴 때도 읽는다. */
    public static final String CARD_PREFIX = "connector-card:";

    /** 승인 카드로 한 화면 조작 단계의 키 앞붙임이다. 쓰는 곳은 {@link BrowserPageActRunner} 다. */
    public static final String BROWSER_CARD_PREFIX = "browser-card:";

    private final ConnectorActionRepository actions;
    private final AgentExecutionRepository executions;
    private final RunWorkLogs contexts;
    private final WorkLogWriter writer;
    private final WorkLogResults results;
    private final ConnectorCatalogCache catalog;
    private final ConnectorSecretArgumentLookup secretArguments;


    /**
     * 판정한 줄을 저장하고, 허용한 쓰기면 같은 트랜잭션에서 작업 기록을 쓴다. 기록이 실패하면 예외가 나가 줄 저장도 되돌려진다.
     */
    public ConnectorAction storeDecided(ConnectorAction action, AgentExecution origin, Optional<ToolPolicy> declared, String argsJson) {
        ConnectorAction saved = actions.saveAndFlush(action);
        if (saved.passed() && writes(saved.risk())) {
            writer.record(entry(contexts.of(origin), saved, declared, WorkLogResults.HOOK_PREFIX + saved.dedupeKey(), argsJson));
        }
        return saved;
    }


    /**
     * 승인 카드로 실행하기 직전에 기록한다. 승인 트랜잭션 안에서 부른다.
     *
     * @throws ApiException 기록하지 못하면 {@code CONNECTOR_UNAVAILABLE}. 트랜잭션이 되돌려져 실행하지 않는다
     */
    public void recordApproved(ConnectorAction action, Optional<ToolPolicy> declared) {
        recordApproved(action, declared, action.executableArgs().orElse(null));
    }


    /** 금융 실행처럼 실행 인자를 승인 줄 밖(실행 원장)에 둔 줄이다. 나머지는 {@link #recordApproved(ConnectorAction, Optional)} 와 같다. */
    public void recordApproved(ConnectorAction action, Optional<ToolPolicy> declared, String argsJson) {
        WorkLogContext context = executions.findById(action.originExecutionId()).map(contexts::of)
            .orElseGet(() -> new WorkLogContext(action.userId(), action.agentId(), null, null, null));
        try {
            writer.record(entry(context, action, declared, CARD_PREFIX + action.publicId(), argsJson));
        } catch (WorkLogUnavailable ex) {
            // 승인 트랜잭션을 되돌려 카드를 기다리는 채로 남긴다. 사용자는 잠시 뒤 다시 승인할 수 있다.
            log.warn("작업 기록을 남기지 못해 승인한 호출을 실행하지 않았다 reason={}", ex.getMessage());
            throw new ApiException(ErrorCode.CONNECTOR_UNAVAILABLE, "work log is unavailable");
        }
    }


    /** 승인 카드로 실행한 결과를 채운다. 결과 저장 트랜잭션 안에서 부른다. */
    public void settleApproved(ConnectorAction action, WorkLogResult result) {
        results.settleBySource(action.userId(), CARD_PREFIX + action.publicId(), result);
    }


    /** 승인 줄의 끝난 상태로 결과를 채운다. 로그인 뒤 이어 갈 기다림처럼 아직 끝나지 않은 상태면 채우지 않는다. */
    public void settleApproved(ConnectorAction action) {
        WorkLogResult result = switch (action.status()) {
            case SUCCEEDED -> WorkLogResult.DONE;
            case FAILED -> WorkLogResult.FAILED;
            case UNKNOWN -> WorkLogResult.UNKNOWN;
            default -> null;
        };
        if (result != null) {
            settleApproved(action, result);
        }
    }


    /** 실행 기록 hook 이 보낸 도구 호출의 끝으로 카드 없이 허용한 줄의 결과를 채운다. 실패해도 기록 옮기기를 막지 않는다. */
    @EventListener
    public void onPluginCallEnded(PluginCallEnded ended) {
        try {
            String dedupeKey = ConnectorActionKey.of(ended.profileName(), ended.rootSessionId(), ended.sessionId(), ended.toolCallId()).value();
            actions.findByDedupeKey(dedupeKey).filter(ConnectorAction::passed).ifPresent(action -> results.settleBySource(
                action.userId(), WorkLogResults.HOOK_PREFIX + dedupeKey, result(action, ended)));
        } catch (RuntimeException ex) {
            log.warn("작업 기록의 결과를 채우지 못했다 profile={} reason={}", ended.profileName(), ex.getClass().getSimpleName());
        }
    }


    /** 사람이 할 일에서 멈춘 답은 완료가 아니다. 멈추기 전에 무엇을 했는지 알 수 없어 결과 모름이다. */
    private WorkLogResult result(ConnectorAction action, PluginCallEnded ended) {
        if (ended.failed()) {
            return failure(action, ended.errorType());
        }
        return ended.handedOff() ? WorkLogResult.UNKNOWN : WorkLogResult.DONE;
    }


    /** 되지 않은 것이 분명하지 않으면 결과 모름이다. 플러그인의 선언을 읽지 못해도 그렇다. */
    private WorkLogResult failure(ConnectorAction action, String errorType) {
        return ConnectorActionDetails.readManifest(catalog, action.connectorId())
            .filter(manifest -> manifest.unknownErrors().certainFailure(errorType)).isPresent() ? WorkLogResult.FAILED : WorkLogResult.UNKNOWN;
    }


    private static boolean writes(ToolRisk risk) {
        return risk != null && risk != ToolRisk.READ;
    }


    private WorkLogEntry entry(WorkLogContext context, ConnectorAction action, Optional<ToolPolicy> declared, String key, String argsJson) {
        Optional<ConnectorManifest> manifest = ConnectorActionDetails.readManifest(catalog, action.connectorId());
        String plugin = manifest.map(ConnectorManifest::title)
            .filter(title -> title != null && !title.isBlank()).orElse(action.connectorId());
        String tool = declared.map(ToolPolicy::title).filter(title -> title != null && !title.isBlank())
            .orElse(action.toolName() == null ? action.hermesTool() : action.toolName());
        WorkLogKind kind = declared.map(policy -> !policy.grantable()).orElse(false) ? WorkLogKind.SEND : WorkLogKind.WRITE;
        // 대상 이름과 번호는 하나씩 나눠 가린다. 하나 때문에 통째로 가리면 무엇을 했는지도, 되살린 것인지도 알 수 없다.
        ListedArguments listed = manifest.map(value -> ListedArguments.of(value, action.hermesTool())).orElse(ListedArguments.NONE);
        Set<String> identifiers = new HashSet<>(listed.ids());
        declared.map(ToolPolicy::identifiers).ifPresent(identifiers::addAll);
        String raw = argsJson == null ? null : secretArguments.forWorkLog(action.connectorId(), action.hermesTool())
            .map(secrets -> ToolDetailRedactor.redactArguments(listed.split(argsJson), identifiers, secrets))
            .orElse(ToolDetailRedactor.UNDECLARED_ARGUMENTS_HIDDEN);
        return new WorkLogEntry(context, kind, plugin, plugin + "에서 " + tool + object(tool) + " 했다", key, raw);
    }


    /** 받침이 있으면 「을」, 없으면 「를」 이다. 한글이 아니면 「을(를)」 이다. */
    static String object(String word) {
        if (!KoreanParticles.endsWithHangul(word)) {
            return "을(를)";
        }
        return Boolean.TRUE.equals(KoreanParticles.closed(word)) ? "을" : "를";
    }
}
