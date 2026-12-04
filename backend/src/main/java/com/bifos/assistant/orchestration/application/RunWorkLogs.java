package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.login.application.port.LoginWorkLogContexts;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import com.bifos.assistant.orchestration.application.dto.PluginCallEnded;
import com.bifos.assistant.orchestration.application.dto.ShellArgs;
import com.bifos.assistant.orchestration.domain.HermesSessionBinding;
import com.bifos.assistant.orchestration.infra.HermesSessionBindingRepository;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.runtime.domain.TruncatedJson;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.worklog.application.WorkLogWriter;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.entity.WorkLog;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 실행 하나로 작업 기록 줄의 맥락을 만들고, 실행 공간의 셸 명령과 파일 쓰기를 작업 기록에 남긴다(ADR-20261203 / work-log, 설계
 * open-agent-tools 「쓰기 계약」 의 셸 행).
 *
 * <p>{@code worklog} 는 대화와 에이전트를 모르므로 대화 공개 번호와 그때 에이전트 이름을 여기서 채운다. 화면은 대화를 공개 번호로만 가리킨다(ADR-025).
 * 플러그인, 화면 조작, 비밀값 기록도 이 맥락을 쓴다. 저장한 로그인은 {@code browser} 의 port 로 부른다.
 *
 * <p>셸 줄은 *
 * 도구 판정({@link EventToolGuard})이 허용으로 답하기 직전에 부른다. 판정은 읽기 전용 트랜잭션이라 기록은 새 트랜잭션에서 커밋한다. 키는
 * {@link WorkLogResults#HOOK_PREFIX} 로 시작해, 실행 기록 hook 의 도구 호출 끝이 오지 않으면 실행 마무리가 결과 모름으로 채운다.
 *
 * <p>요약과 대상은 인자를 읽지 않고 정한다(설계 DECISION2). 원문은 ADR-047 의 가림을 거친 인자다. 읽기만 하는 {@code read_file},
 * {@code search_files} 는 기록하지 않는다(설계 DECISION3).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RunWorkLogs implements LoginWorkLogContexts {

    /** 셸 계열 Hermes 도구 이름이다. 원본은 {@code hermes/tests/hermes_contract.py} 의 {@code terminal}, {@code file}, {@code code_execution} toolset 이다. */
    public static final Set<String> SHELL_TOOLS = Set.of(
        "terminal", "process_manage", "read_file", "write_file", "patch", "search_files", "execute_code");
    /** 셸 계열 가운데 작업 기록에 남기는 이름이다. */
    static final Set<String> RECORDED_TOOLS = Set.of("terminal", "process_manage", "write_file", "patch", "execute_code");
    /** 셸 줄의 키 앞붙임이다. 플러그인 줄과 같은 호출 번호여도 겹치지 않게 한다. */
    static final String KEY_PREFIX = WorkLogResults.HOOK_PREFIX + "shell:";
    static final String TARGET = "실행 공간";
    static final String SUMMARY = "실행 공간에서 명령을 실행했다";
    /** fos-ctx 가 코드 실행 안의 호출에 만드는 호출 번호의 앞붙임이다. 실행 기록 hook 은 이 번호로 결과를 보내지 않는다. */
    static final String CODE_EXEC_PREFIX = "code-exec:";

    private final ConversationRepository conversations;
    private final AgentRepository agents;
    private final WorkLogWriter writer;
    private final WorkLogResults results;
    private final HermesSessionBindingRepository bindings;
    private final AgentExecutionRepository executions;


    /** 실행 번호로 찾은 실행의 맥락이다. 실행이 없거나 찾지 못하면 사용자만 있는 맥락이다. */
    @Override
    public WorkLogContext of(Long userId, Long executionId) {
        return (executionId == null ? Optional.<AgentExecution>empty() : executions.findById(executionId))
            .filter(execution -> userId.equals(execution.userId()))
            .map(this::of)
            .orElseGet(() -> new WorkLogContext(userId, null, null, null, null));
    }


    /** 그 실행의 사용자, 에이전트, 대화, 실행 번호다. 지운 에이전트와 대화는 비운다. */
    public WorkLogContext of(AgentExecution execution) {
        return new WorkLogContext(
            execution.userId(),
            execution.agentId(),
            execution.agentId() == null ? null : agents.findById(execution.agentId()).map(Agent::name).orElse(null),
            execution.conversationId() == null ? null
                : conversations.findById(execution.conversationId()).map(Conversation::publicId).orElse(null),
            execution.id());
    }


    /** 작업 기록에 남기는 셸 계열 이름인가. */
    public static boolean recorded(String hermesTool) {
        return RECORDED_TOOLS.contains(hermesTool);
    }


    /**
     * 허용할 셸 호출 하나를 새 트랜잭션에서 커밋한다. 같은 호출이 다시 오면 앞 줄을 쓴다.
     *
     * @param args 인자. 옛 fos-ctx 질의(v1)는 인자를 보내지 않아 null 이고 원문 없이 쓴다
     * @throws RuntimeException 기록하지 못했을 때. 부르는 쪽은 막는다
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(AgentExecution execution, String profileName, String rootSessionId, String sessionId, String toolCallId,
        ShellArgs args) {
        if (args == null) {
            // 옛 fos-ctx(v1) 질의다. 운영의 fos-ctx 가 모두 1.25.0 이상이 된 것을 이 로그로 확인한 뒤 v1 셸 허용을 뺀다(rule-66)
            log.warn("옛 fos-ctx 의 셸 질의라 원문 없이 기록했다 profile={}", profileName);
        }
        // 잘린 인자는 닫아서 가린다. 손상된 JSON 은 가림이 통째로 가려 앞부분이 사라진다
        String raw = args == null ? null
            : ToolDetailRedactor.redactArguments(args.totalBytes() == null ? args.text() : TruncatedJson.close(args.text()));
        WorkLog row = writer.record(new WorkLogEntry(of(execution), WorkLogKind.SHELL, TARGET, SUMMARY,
            key(profileName, rootSessionId, sessionId, toolCallId), raw,
            args == null ? null : args.totalBytes(), args == null ? null : args.totalSha256()));
        if (execution.status() != ExecutionStatus.RUNNING && toolCallId.startsWith(CODE_EXEC_PREFIX)) {
            // 끝난 실행이 맡긴 자식의 코드 실행 안 호출이다. hook 결과가 오지 않고 실행 마무리도 이미 지나 결과 모름으로 바로 채운다
            results.settle(row.id(), WorkLogResult.UNKNOWN);
        }
    }


    /**
     * 실행 기록 hook 이 보낸 도구 호출의 끝으로 셸 줄의 결과를 채운다. 판정과 같은 순서로 실행을 풀어 사용자를 정한다. 도는 실행을 찾지 못하면 실행
     * 마무리가 이미 결과 모름으로 채웠으므로 하지 않는다. 실패해도 기록 옮기기를 막지 않는다.
     */
    @EventListener
    public void onToolCallEnded(PluginCallEnded ended) {
        try {
            owner(ended).ifPresent(execution -> results.settleBySource(execution.userId(),
                key(ended.profileName(), ended.rootSessionId(), ended.sessionId(), ended.toolCallId()),
                ended.failed() ? WorkLogResult.FAILED : WorkLogResult.DONE));
        } catch (RuntimeException ex) {
            log.warn("셸 작업 기록의 결과를 채우지 못했다 profile={} reason={}", ended.profileName(), ex.getClass().getSimpleName());
        }
    }


    private Optional<AgentExecution> owner(PluginCallEnded ended) {
        Optional<HermesSessionBinding> binding = bindings.findByProfileNameAndSessionId(ended.profileName(), ended.sessionId());
        if (binding.isPresent()) {
            return binding.get().rootSessionId().equals(ended.rootSessionId())
                ? executions.findById(binding.get().originExecutionId())
                : Optional.empty();
        }
        List<AgentExecution> running = executions.findTop2ByHermesSessionIdAndStatusAndProfileName(
            ended.rootSessionId(), ExecutionStatus.RUNNING, ended.profileName());
        return running.size() == 1 ? Optional.of(running.get(0)) : Optional.empty();
    }


    /** 플러그인 판정 줄의 키({@code ConnectorActionKey})와 같은 모양이다. 첫 줄이 달라 같은 호출 번호의 플러그인 키와 겹치지 않는다. */
    static String key(String profileName, String rootSessionId, String sessionId, String toolCallId) {
        return KEY_PREFIX + Sha256.hex(String.join("\n", "v1-shell", profileName, rootSessionId, sessionId, toolCallId));
    }
}
