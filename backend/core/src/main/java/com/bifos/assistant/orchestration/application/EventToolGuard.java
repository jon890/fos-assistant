package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.orchestration.application.dto.ShellArgs;
import com.bifos.assistant.orchestration.application.dto.ToolGuardAnswer;
import com.bifos.assistant.orchestration.application.port.ProactiveToolRefusals;
import com.bifos.assistant.orchestration.domain.HermesSessionBinding;
import com.bifos.assistant.orchestration.infra.HermesSessionBindingRepository;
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
 * 안전 목록 밖의 도구 호출 하나가 사건 살펴보기나 아침 브리핑 트리에서 왔는지 판정한다(ADR-20261105 / event-watch, ADR-20261130 /
 * morning-briefing).
 *
 * <p>사람이 없는 실행(예약 작업, 먼저 살펴보기, 그 결과를 전하는 turn)의 그림 만들기와 Hermes 내장 위임, 되묻기도 여기서 막는다
 * (ADR-20261119 / image-gen-defaults, 스펙 open-agent-tools DECISION23). 사건 살펴보기 트리는 셸 계열만 허용하고 나머지는 막는다. 실행을 찾지 못한 호출은 Control Plane 밖에서 연 session 이라 이 판정으로 막지 않는다.
 *
 * <p>순서는 {@code docs/features/proactive/proactive/design.md} 의 「사건 실행의 도구 판정」 이 갖는다. 자식 등록, 루트 session 에서 도는 실행,
 * 점검 대화, 그 profile 에서 도는 사건 살펴보기를 차례로 본다. 사건 실행은 점검 대화에서만 돌기 때문에, 도는 실행으로 풀린 보통 대화와
 * 점검 대화의 사용자 turn 은 그 실행의 판정을 따른다.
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

    /** 맡길 일 탭의 비서 제안 트리에서 막을 때 모델이 받는 글이다. 맡은 전문 에이전트의 셸과 브라우저 조작도 여기서 막힌다(ADR-20261208 / task-suggestions). */
    static final ToolFailureText SUGGEST_MESSAGE = ToolFailureText.alternative(
        "이번 실행은 사람이 보지 않는 맡길 일 제안 고르기라 이 도구를 쓸 수 없다. 다시 부르지 않는다.", "기억 도구와 붙은 플러그인의 읽기 도구로 살펴본다");
    /** 기억 작업(처음 채우기, 하루 정리) 트리에서 막을 때 모델이 받는 글이다(ADR-20261203 / personal-knowledge, ADR-20261204 / memory-job-runs). */
    static final ToolFailureText MEMORY_JOB_MESSAGE = ToolFailureText.alternative(
        "이번 실행은 사람이 보지 않는 기억 정리라 이 도구를 쓸 수 없다. 다시 부르지 않는다.", "기억 도구(memory_search, memory_read)로 살펴본다");
    /**
     * 안전 목록 가운데 바깥에 닿는 도구다. fos-ctx 가 session 마다 처음 한 번 묻는다. 다른 판정보다 앞에서 따로 답해 사건 살펴보기와 아침 브리핑의 웹 검색은
     * 지금처럼 허용하고 기억 작업 트리에서만 막는다(설계 memory-capture-rules 의 「하루 정리 실행」).
     */
    static final Set<String> OUTWARD_SAFE_TOOLS = Set.of("web_search", "web_extract", "vision_analyze");
    /**
     * fos-ctx 가 안전 목록의 바깥 도구를 물을 때 서명하는 도구 호출 번호의 접두사다. 로컬 이미지를 읽는 {@code vision_analyze} 처럼 안전 목록 밖의 같은 이름 호출은 이
     * 접두사가 없어 아래 보통 판정을 받는다.
     */
    static final String OUTWARD_CALL_PREFIX = "outward:";
    /** 사람이 없는 실행에서 그림 만들기를 막을 때 모델이 받는 글이다(스펙 generated-image REQ14). */
    static final ToolFailureText IMAGE_MESSAGE = ToolFailureText.askUser(
        "이번 실행은 사람이 직접 부탁한 것이 아니라(예약 작업, 먼저 살펴보기, 그 결과를 전하는 실행) 그림을 만들 수 없다. "
            + "다시 부르지 말고 결과에 그림은 만들지 못했다고 적는다. 사용자가 대화에서 직접 부탁하면 만들 수 있다.");
    /** 사람이 없는 실행에서 Hermes 내장 위임과 되묻기를 막을 때 모델이 받는 글이다(스펙 open-agent-tools DECISION23). */
    static final ToolFailureText UNATTENDED_MESSAGE = ToolFailureText.alternative(
        "이번 실행은 사람이 없는 실행이라 이 도구를 쓸 수 없다. 다시 부르지 않는다.",
        "다른 에이전트에 맡기려면 맡기기 도구(agent_delegate)를 쓰고, 사용자에게 물을 것은 결과에 적는다");
    /** Hermes 내장 위임과 되묻기 도구 이름이다. 원본은 {@code hermes/tests/hermes_contract.py} 의 {@code delegation}, {@code clarify} toolset 이다. */
    static final Set<String> UNATTENDED_BLOCKED_TOOLS = Set.of("delegate_task", "clarify");
    /** Hermes 의 그림 만들기 도구다. 구독 한도를 쓰므로 사람이 연 실행에서만 부른다. */
    static final String IMAGE_TOOL = "image_generate";
    /** 끝난 판단 실행의 도구 호출을 막을 때의 글이다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」, 설계 DECISION32). */
    static final ToolFailureText JUDGE_MESSAGE = ToolFailureText.alternative(
        "이번 판단 실행은 이미 끝나거나 원래 실행이 중지되어 도구를 쓸 수 없다. 다시 부르지 않는다.", "최종 판단 결과만 JSON 으로 답한다");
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
    private final ProactiveToolRefusals refusals;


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
        if (checks.eventRunningOn(profileName)) {
            return blocked(profileName, UNRESOLVED_MESSAGE, "모르는 session 이고 그 profile 에서 사건 살펴보기가 돈다");
        }
        if (RunWorkLogs.SHELL_TOOLS.contains(hermesTool) && conversations.existsSession(profileName, sessionId, rootSessionId)) {
            return blocked(profileName, UNRESOLVED_MESSAGE, "대화의 session 인데 셸 호출의 실행을 풀지 못했다");
        }
        // 대화에 없는 session 은 Control Plane 밖에서 연 운영자 경로라 기록하지 않고 통과한다
        return ToolGuardAnswer.allow();
    }


    /**
     * 바깥에 닿는 안전 목록 도구의 질의다. 풀린 실행이 기억 작업 트리나 비서 제안 트리면 막는다. 실행을 풀지 못했으면 그 profile 에서 하루 정리나 비서 제안이 도는 동안만 막는다. 그 밖은
     * 모두 허용한다. 작업 기록에 남기지 않는다.
     */
    private ToolGuardAnswer outward(String profileName, String rootSessionId, String sessionId) {
        Optional<AgentExecution> execution = bindings.findByProfileNameAndSessionId(profileName, sessionId)
            .filter(binding -> binding.rootSessionId().equals(rootSessionId))
            .flatMap(binding -> executions.findById(binding.originExecutionId()))
            .or(() -> {
                List<AgentExecution> running = executions.findTop2ByHermesSessionIdAndStatusAndProfileName(
                    rootSessionId, ExecutionStatus.RUNNING, profileName);
                return running.size() == 1 ? Optional.of(running.get(0)) : Optional.empty();
            });
        if (execution.isPresent()) {
            if (checks.memoryJobTree(execution.get())) {
                return blocked(profileName, MEMORY_JOB_MESSAGE, "바깥 도구를 부른 실행이 기억 작업 트리다");
            }
            // 비서 제안은 기억과 붙은 플러그인만 읽는다. 웹 검색과 바깥 페이지 읽기도 막는다(ADR-20261208 / task-suggestions)
            return checks.isSuggestTree(execution.get())
                ? blocked(profileName, SUGGEST_MESSAGE, "바깥 도구를 부른 실행이 비서 제안 트리다")
                : ToolGuardAnswer.allow();
        }
        if (checks.organizeRunningOn(profileName) || checks.suggestRunningOn(profileName)) {
            return blocked(profileName, UNRESOLVED_MESSAGE, "모르는 session 의 바깥 도구이고 그 profile 에서 하루 정리나 비서 제안이 돈다");
        }
        return ToolGuardAnswer.allow();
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
        if (checks.isEventTree(execution)) {
            // 사건 실행이 더 받는 것은 셸 계열뿐이다. 호출은 작업 기록에 남고 실행이 끝나면 사용자에게 알린다.
            if (RunWorkLogs.SHELL_TOOLS.contains(hermesTool)) {
                return ToolGuardAnswer.allow();
            }
            return blocked(profileName, refusals.eventRefusal(), via + "가 사건 살펴보기 트리다");
        }
        if (checks.isBriefingTree(execution)) {
            return blocked(profileName, refusals.briefingRefusal(), via + "가 아침 브리핑 트리다");
        }
        if (checks.isSuggestTree(execution)) {
            return blocked(profileName, SUGGEST_MESSAGE, via + "가 비서 제안 트리다");
        }
        if (checks.memoryJobTree(execution)) {
            return blocked(profileName, MEMORY_JOB_MESSAGE, via + "가 기억 작업 트리다");
        }
        // 트리 루트로 본다. 사람이 없는 실행이 맡긴 하위 실행과 그 결과를 전하는 turn 도 여기서 막힌다.
        if (UNATTENDED_BLOCKED_TOOLS.contains(hermesTool) && owners.unattendedTree(execution)) {
            return blocked(profileName, UNATTENDED_MESSAGE, via + "가 사람이 없는 실행인데 " + hermesTool + " 을 부르려 했다");
        }
        if (IMAGE_TOOL.equals(hermesTool) && owners.unattendedTree(execution)) {
            return blocked(profileName, IMAGE_MESSAGE, via + "가 사람이 없는 실행인데 그림을 만들려 했다");
        }
        return ToolGuardAnswer.allow();
    }


    private static ToolGuardAnswer blocked(String profileName, ToolFailureText message, String reason) {
        log.info("도구 호출을 막았다 profile={} reason={}", profileName, reason);
        return ToolGuardAnswer.block(message.text());
    }
}
