package com.bifos.assistant.orchestration.trace.application;

import com.bifos.assistant.model.provider.application.ModelProviderDeclarations;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.orchestration.trace.application.dto.ShellArgs;
import com.bifos.assistant.orchestration.trace.application.dto.ToolGuardAnswer;
import com.bifos.assistant.orchestration.trace.domain.entity.HermesSessionBinding;
import com.bifos.assistant.orchestration.trace.infra.repository.HermesSessionBindingRepository;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 실행 맥락에 따라 도구 호출의 안전 경계를 판정한다.
 *
 * <p>사람이 없는 실행은 되묻기를 받지 않고, 맡은 실행의 되묻기는 질문 카드 도구로 돌린다. 일반 도구는 허용하며 프로필 처음 나누기는 외부로 기억을 보내지 못하도록 격리한다.
 *
 * <p>순서는 {@code docs/features/proactive/proactive/design.md} 의 「사건 실행의 도구 판정」 이 갖는다. 자식 등록, 루트 session 에서 도는 실행,
 * 점검 대화, 그 profile 에서 도는 기억 정리와 프로필 처음 나누기를 차례로 본다. 도는 실행으로 풀린 호출은 그 실행의 판정을 따른다.
 *
 * <p>허용하는 셸 명령과 파일 쓰기는 답하기 전에 작업 기록을 커밋하고, 커밋하지 못하면 막는다({@link RunWorkLogs}, ADR-20261203 /
 * work-log). 판단 실행의 셸 호출은 판단 실행 줄에 도구 이름과 결과만 남긴다. 실행을 풀지 못한 셸 계열 호출은 그 session 이 Control Plane 대화의 것이면 막는다. 등록하지 못한 자식이나 끝난 실행 뒤에 남은
 * 호출이 기록 없이 실행되지 않게 하려는 것이다.
 *
 * <p>{@code mcp} 패키지의 인증 주체를 모르게 하려고 profile 이름과 session 을 문자열로 받는다. 까닭은 로그에만 남기고 session 값은
 * 적지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class EventToolGuard {

    /** 프로필 처음 나누기의 격리 경계다. */
    static final ToolFailureText MEMORY_JOB_MESSAGE = ToolFailureText.alternative(
        "이번 실행은 프로필을 나누는 실행이라 이 도구를 쓸 수 없다. 다시 부르지 않는다.", "입력으로 받은 글만 보고 답한다");
    /** fos-ctx 가 안전 목록의 바깥 도구를 session 마다 처음 한 번 묻는다. */
    static final Set<String> OUTWARD_SAFE_TOOLS = Set.of("web_search", "web_extract", "vision_analyze");
    /** 안전 목록의 바깥 도구를 물을 때 서명하는 도구 호출 번호의 접두사다. */
    static final String OUTWARD_CALL_PREFIX = "outward:";
    /** 사람이 없는 실행은 답을 받을 수 없다. */
    static final ToolFailureText UNATTENDED_MESSAGE = ToolFailureText.alternative(
        "이번 실행은 사람이 없는 실행이라 되물을 수 없다. 다시 부르지 않는다.", "사용자에게 물을 것은 결과에 적는다");
    /** 맡은 실행의 되묻기 카드는 사용자에게 가지 않는다. 질문 카드 도구가 받지 않는 실행도 있어 그때의 자리를 함께 알린다. */
    static final ToolFailureText DELEGATED_MESSAGE = ToolFailureText.alternative(
        "맡은 일에서는 이 도구의 질문이 사용자에게 가지 않는다. 다시 부르지 않는다.",
        "ask_user(mcp__fos_assistant__ask_user)로 묻는다. 그 도구도 쓸 수 없으면 물을 것을 결과에 적는다");
    /** 끝난 판단 실행의 도구 호출을 막을 때의 글이다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」, 설계 DECISION32). */
    static final ToolFailureText JUDGE_MESSAGE = ToolFailureText.alternative(
        "이번 판단 실행은 이미 끝나거나 원래 실행이 중지되어 도구를 쓸 수 없다. 다시 부르지 않는다.", "최종 판단 결과만 JSON 으로 답한다");
    /** 예약 작업이 시킨 쓰기를 읽는 판단은 도구 없이 지시만 보고 답한다(docs/features/proactive/scheduled-write-permission/design.md 의 「시킨 쓰기 읽기」). */
    static final ToolFailureText NO_TOOLS_MESSAGE = ToolFailureText.alternative(
        "이번 판단 실행은 도구를 쓸 수 없다. 다시 부르지 않는다.", "입력만 보고 최종 판단 결과를 JSON 으로 답한다");
    /** 어느 실행인지 풀지 못해 막을 때의 글이다. */
    static final ToolFailureText UNRESOLVED_MESSAGE = ToolFailureText.askUser("이 도구 호출의 실행 맥락을 확인하지 못해 막았다. 다시 부르지 않는다.");
    /** 셸 명령을 작업 기록에 남기지 못해 막을 때의 글이다(스펙 open-agent-tools DECISION30). */
    static final ToolFailureText WORK_LOG_MESSAGE = ToolFailureText.alternative(
        "작업 기록을 남기지 못해 이 명령을 실행하지 않았다.", "실행 공간을 쓰지 않는 도구가 있으면 그것으로 해 보고, 없으면 잠시 뒤 다시 해 달라고 알린다");

    private final HermesSessionBindingRepository bindings;
    private final AgentExecutionRepository executions;
    private final ConversationRepository conversations;
    private final ProactiveCheckGuard checks;
    private final SessionOwnerResolver owners;
    private final RunWorkLogs shellLogs;
    private final LoginJudgeExecutions judges;
    /** 허용 답에 실을 모델 이름을 선언에서 만든다. 선언을 읽지 못하면 저장된 이름을 쓴다. */
    private final ModelProviderDeclarations providers;


    /**
     * @param profileName 토큰이 증명한 profile
     * @param rootSessionId 서명을 확인한 루트 session
     * @param sessionId 서명을 확인한, 도구를 부른 session
     * @param hermesTool 서명을 확인한 도구의 등록 이름
     * @param toolCallId 서명을 확인한 도구 호출 번호. 셸 줄의 키가 된다
     * @param args 서명을 확인한 셸 인자. 셸 밖 도구의 v1 질의는 null 이다
     */
    public ToolGuardAnswer decide(
        String profileName, String rootSessionId, String sessionId, String hermesTool, String toolCallId, ShellArgs args) {
        if (RunSession.synthetic(rootSessionId) || RunSession.synthetic(sessionId)) {
            return blocked(profileName, ToolFailureText.askUser("합성 평가에서는 격리된 화면 도구만 쓸 수 있습니다."), "합성 평가 세션");
        }
        if (RunSession.withoutTools(rootSessionId) || RunSession.withoutTools(sessionId)) {
            return blocked(profileName, NO_TOOLS_MESSAGE, "도구 없이 답하는 판단 실행의 session 이다");
        }
        // 도는 판단은 일반 실행과 같은 도구 권한을 갖는다. 끝난 판단은 운영자 session 으로 해석되지 않게 한다.
        boolean judgment = judges.judgeSession(profileName, rootSessionId, sessionId);
        if (judgment) {
            List<AgentExecution> judging = executions.findTop2ByHermesSessionIdAndStatusAndProfileName(rootSessionId, ExecutionStatus.RUNNING, profileName);
            if (judging.size() != 1 || owners.rootCancelled(judging.getFirst())) {
                return blocked(profileName, JUDGE_MESSAGE, "끝난 판단 실행의 session 이거나 루트 실행이 중지됐다");
            }
        }
        if (OUTWARD_SAFE_TOOLS.contains(hermesTool) && toolCallId != null && toolCallId.startsWith(OUTWARD_CALL_PREFIX)) {
            return outward(profileName, rootSessionId, sessionId);
        }
        Call call = new Call(profileName, rootSessionId, sessionId, hermesTool, toolCallId, args, judgment);
        Optional<HermesSessionBinding> binding = bindings.findByProfileNameAndSessionId(profileName, sessionId);
        if (binding.isPresent()) {
            if (!binding.get().rootSessionId().equals(rootSessionId)) {
                return blocked(profileName, UNRESOLVED_MESSAGE, "등록의 루트가 서명한 루트와 다르다");
            }
            Optional<AgentExecution> origin = executions.findById(binding.get().originExecutionId());
            if (origin.isEmpty()) {
                return blocked(profileName, UNRESOLVED_MESSAGE, "등록의 origin 실행이 없다");
            }
            return judge(call, origin.get(), "등록된 자식");
        }
        List<AgentExecution> running = executions.findTop2ByHermesSessionIdAndStatusAndProfileName(
            rootSessionId, ExecutionStatus.RUNNING, profileName);
        if (running.size() > 1) {
            return blocked(profileName, UNRESOLVED_MESSAGE, "루트에서 도는 실행이 둘 이상이다");
        }
        if (running.size() == 1) {
            return judge(call, running.get(0), "루트에서 도는 실행");
        }
        if (conversations.existsSessionWithPurpose(profileName, sessionId, rootSessionId, ConversationPurpose.CHECKS)) {
            return blocked(profileName, UNRESOLVED_MESSAGE, "점검 대화의 session 인데 도는 실행이 없다");
        }
        if (checks.organizeRunningOn(profileName) || checks.profileSeedRunningOn(profileName)) {
            return blocked(profileName, UNRESOLVED_MESSAGE, "모르는 session 이고 그 profile 에서 기억 정리나 프로필 처음 나누기가 돈다");
        }
        if (RunWorkLogs.SHELL_TOOLS.contains(hermesTool) && conversations.existsSession(profileName, sessionId, rootSessionId)) {
            return blocked(profileName, UNRESOLVED_MESSAGE, "대화의 session 인데 셸 호출의 실행을 풀지 못했다");
        }
        // 대화에 없는 session 은 Control Plane 밖에서 연 운영자 경로라 기록하지 않고 통과한다
        return ToolGuardAnswer.allow();
    }


    /**
     * 바깥에 닿는 안전 목록 도구의 질의다. 프로필 처음 나누기는 격리한다. 실행을 풀지 못했으면 기억 정리가 도는 동안 막는다. 작업 기록에 남기지 않는다.
     */
    private ToolGuardAnswer outward(String profileName, String rootSessionId, String sessionId) {
        Optional<HermesSessionBinding> binding = bindings.findByProfileNameAndSessionId(profileName, sessionId);
        if (binding.isPresent()) {
            if (!binding.get().rootSessionId().equals(rootSessionId)) {
                return blocked(profileName, UNRESOLVED_MESSAGE, "등록의 루트가 서명한 루트와 다르다");
            }
            Optional<AgentExecution> origin = executions.findById(binding.get().originExecutionId());
            if (origin.isEmpty()) {
                return blocked(profileName, UNRESOLVED_MESSAGE, "등록의 origin 실행이 없다");
            }
            return outwardFrom(profileName, origin.get());
        }
        List<AgentExecution> running = executions.findTop2ByHermesSessionIdAndStatusAndProfileName(
            rootSessionId, ExecutionStatus.RUNNING, profileName);
        if (running.size() > 1) {
            return blocked(profileName, UNRESOLVED_MESSAGE, "루트에서 도는 실행이 둘 이상이다");
        }
        if (running.size() == 1) {
            return outwardFrom(profileName, running.getFirst());
        }
        if (checks.organizeRunningOn(profileName) || checks.profileSeedRunningOn(profileName)) {
            return blocked(profileName, UNRESOLVED_MESSAGE, "모르는 session 의 바깥 도구이고 그 profile 에서 기억 정리가 돈다");
        }
        return ToolGuardAnswer.allow();
    }


    private ToolGuardAnswer outwardFrom(String profileName, AgentExecution execution) {
        return checks.restrictedMemoryTree(execution)
            ? blocked(profileName, MEMORY_JOB_MESSAGE, "바깥 도구를 부른 실행이 프로필 처음 나누기 트리다")
            : allow(execution);
    }


    /** 서명을 확인한 질의 하나다. */
    private record Call(String profileName, String rootSessionId, String sessionId, String hermesTool, String toolCallId, ShellArgs args,
        boolean judgment) {
    }


    private ToolGuardAnswer judge(Call call, AgentExecution execution, String via) {
        ToolGuardAnswer answer = judge(call.profileName(), execution, call.hermesTool(), via);
        if (!answer.allowed() || !RunWorkLogs.recorded(call.hermesTool())) {
            return answer;
        }
        if (call.args() == null) {
            // 셸 계열 호출은 인자를 함께 보내는 v2 질의만 받는다. 인자가 없으면 작업 기록의 원문을 남길 수 없다
            log.warn("셸 인자가 없는 질의라 막았다 profile={}", call.profileName());
            return ToolGuardAnswer.block(WORK_LOG_MESSAGE.text());
        }
        if (call.judgment()) {
            // 판단의 원문은 보존하지 않는다. 실행 기록 hook 에서 도구 이름과 결과만 남긴다.
            return answer;
        }
        try {
            shellLogs.record(execution, call.profileName(), call.rootSessionId(), call.sessionId(), call.toolCallId(), call.args());
            return answer;
        } catch (RuntimeException ex) {
            log.warn("셸 작업 기록을 남기지 못해 막았다 profile={} reason={}", call.profileName(), ex.getClass().getSimpleName());
            return ToolGuardAnswer.block(WORK_LOG_MESSAGE.text());
        }
    }


    private ToolGuardAnswer judge(String profileName, AgentExecution execution, String hermesTool, String via) {
        if (checks.restrictedMemoryTree(execution)) {
            return blocked(profileName, MEMORY_JOB_MESSAGE, via + "가 프로필 처음 나누기 트리다");
        }
        if ("clarify".equals(hermesTool) && (execution.subtaskId() != null || execution.delegationKey() != null)) {
            return blocked(profileName, DELEGATED_MESSAGE, via + "가 맡은 실행인데 내장 도구로 되물으려 했다");
        }
        if ("clarify".equals(hermesTool) && owners.unattendedTree(execution)) {
            return blocked(profileName, UNATTENDED_MESSAGE, via + "가 사람이 없는 실행인데 되물으려 했다");
        }
        return allow(execution);
    }


    /**
     * 푼 실행의 모델 단계와 이름을 허용 답에 싣는다. 단계가 없으면 두 칸을 비운다.
     * 선언은 이미 읽은 목록만 보고, 없으면 저장된 모델 이름을 준다. 부모 실행은 다시 찾지 않는다.
     */
    private ToolGuardAnswer allow(AgentExecution execution) {
        String tier = execution.modelTier();
        if (tier == null || tier.isBlank()) {
            return ToolGuardAnswer.allow();
        }
        String stored = execution.model();
        String label = providers.cachedByHermesProvider(execution.provider())
            .map(declaration -> declaration.modelLabel(stored))
            .orElse(null);
        if (label == null) {
            label = stored;
        }
        return ToolGuardAnswer.allow(tier, label);
    }


    private static ToolGuardAnswer blocked(String profileName, ToolFailureText message, String reason) {
        log.info("도구 호출을 막았다 profile={} reason={}", profileName, reason);
        return ToolGuardAnswer.block(message.text());
    }
}
