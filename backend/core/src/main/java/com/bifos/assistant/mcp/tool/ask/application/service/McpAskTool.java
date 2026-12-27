package com.bifos.assistant.mcp.tool.ask.application.service;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.McpCaptureJudge;
import com.bifos.assistant.mcp.application.port.PurchaseSubmissions;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.ask.application.dto.AskFailure;
import com.bifos.assistant.mcp.tool.ask.application.dto.AskUserArguments;
import com.bifos.assistant.memory.application.CardMemories;
import com.bifos.assistant.memory.application.dto.CardMemoryPlace;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.subtask.application.dto.AskOutcome;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.AskSave;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 맡은 에이전트가 사람에게 묻는 질문 카드 도구 {@code ask_user} 다(docs/features/agent/delegated-ask/design.md 의 「질문 올리기」). 인자와 결과는 실행
 * 기록에 남지 않는다({@code WithheldToolContent}).
 *
 * <p>Control Plane 은 질문이 카드로 그려질 수 있는 모양과 부른 실행이 물을 수 있는지만 본다. 무엇을 물을지, 기억한 선호로 무엇을 권할지는 모델이 정한다. 모양이
 * 틀리면 아무것도 저장하지 않고 고칠 칸을 적어 거절해 그 에이전트가 붙여 다시 부르게 한다(스펙 DECISION4, DECISION9).
 *
 * <p>하위 작업의 실행이 루트 session 에서 부른 호출만 받는다. Hermes 내장 하위 에이전트는 자기 session 이 하위 작업 실행에 묶여 같은 실행으로 풀리므로, 그
 * 호출을 받으면 하위 에이전트가 물은 뒤에도 부모가 계속 돈다.
 */
@Component
@RequiredArgsConstructor
public class McpAskTool implements McpTool<AskUserArguments> {
    private static final String OPENED = "질문을 올렸다. 사람이 카드에서 답하면 이 session 으로 답이 온다. 지금까지 한 것과 남은 것을 짧게 정리하고 이 실행을 끝낸다. "
        + "결과 글에 질문을 다시 쓰지 않는다.";

    /**
     * 권장은 결정이 아니라 제안이라고 알리는 글이다. 맡긴 지시가 "답을 받기 전에 정하지 말라" 고 하면 맡은 에이전트가 권장 칸을 비워 거절받고 묻지 않고
     * 끝낸 실패가 있었다(품질 묶음 문항 {@code card-answer-becomes-recommendation}, 2026-12-11). 도구 설명({@code ask_user.md})과 거절 글에 함께 둔다.
     */
    private static final String RECOMMENDED_IS_SUGGESTION = "선택지가 있으면 권장을 꼭 둔다. 권장은 사람이 고르기 전에 미리 골라 보이는 제안일 뿐 결정이 아니므로, "
        + "맡긴 지시가 답을 받기 전에 정하지 말라고 해도 권장을 둔다. 고를 근거가 없으면 한쪽을 권장하고 reason 에 근거가 없어 먼저 골라 두었다고 쓴다. ";

    private final DelegatedAskOpening askOpening;
    private final CardMemories cardMemories;
    private final McpCaptureJudge judge;
    private final PurchaseSubmissions purchases;


    @Override
    public McpToolName name() {
        return McpToolName.ASK_USER;
    }


    @Override
    public int order() {
        return 110;
    }


    @Override
    public String lead() {
        return "Ask the user with a question card while doing delegated work.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.ASKS_USER);
    }


    @Override
    public Class<AskUserArguments> arguments() {
        return AskUserArguments.class;
    }


    @Override
    public ToolVariant variant() {
        return ToolVariant.builder().fills(List.of(range("titleRange", AskSave.MAX_TITLE), range("contentRange", AskSave.MAX_CONTENT),
            range("questionsRange", AskContent.MAX_QUESTIONS), range("optionsRange", AskContent.MAX_OPTIONS))).build();
    }


    private static ToolVariant.Fill range(String name, int max) {
        return new ToolVariant.Fill(name, "1~" + max);
    }


    /** 모양을 검사하고 질문을 올린다. 저장 선택지는 서버가 저장할 내용을 설명으로 만들어 올린다. */
    @Override
    public McpToolResult call(McpCaller caller, AskUserArguments arguments) {
        AskContent content = arguments.content();
        var doubts = arguments.doubts();
        if (!doubts.isEmpty()) {
            var waiting = purchases.doubtfulOrders(caller.originExecution());
            if (doubts.size() > 1 || waiting.isEmpty() || !waiting.get().checkId().equals(doubts.getFirst().checkId())) {
                return invalid(List.of("questions[].orderCheckId: 이번 주문인지 물으라고 한 글의 번호를 질문 하나에만 넣는다. 그런 글을 받지 않았으면 뺀다"));
            }
            content = content.doubting(doubts.getFirst(), waiting.get().orders());
        }
        List<String> problems = content.problems();
        if (!problems.isEmpty()) {
            return invalid(problems);
        }
        if (!Objects.equals(caller.context().sessionId(), caller.context().rootSessionId())) {
            return failure("NOT_ALLOWED", "하위 에이전트에서는 묻지 못한다.", "물을 것을 결과로 돌려주고 부모 에이전트가 묻는다");
        }
        AskContent shown = content.saves().isEmpty() ? content : content.showing(placed(caller, content.saves(), problems));
        problems.addAll(shown.problems());
        if (!problems.isEmpty()) {
            return invalid(problems);
        }
        AskOutcome outcome = askOpening.ask(caller.user().id(), caller.executionId(), shown);
        return switch (outcome) {
            case OPENED -> McpToolResult.text(OPENED);
            case NOT_DELEGATED -> failure("NOT_ALLOWED", "이 도구는 맡긴 일을 하는 실행에서만 쓴다.", "대화 답에서는 답 끝의 <ask> 형식으로 묻는다");
            case NOT_IN_WORK -> failure("NOT_ALLOWED", "이 실행에서는 질문 카드를 올릴 수 없다.", "물을 것을 결과 글에 적고 끝낸다");
            case STOPPING -> failure("STOPPING", "그만두는 중이거나 끝난 일이다.", "묻지 말고 지금까지 한 것으로 끝낸다");
            case ALREADY_ASKED -> failure("ALREADY_ASKED", "이미 질문을 올렸다.", "다시 묻지 말고 지금 끝낸다");
            case CHILDREN_RUNNING -> failure("CHILDREN_RUNNING", "맡긴 실행이 아직 돈다.", "맡긴 실행이 끝나거나 멈춘 뒤 묻는다");
        };
    }


    /** 저장할 내용에 영역 이름과 출처를 붙인다. 비밀값이거나 이 에이전트가 기억을 남길 수 없는 영역이면 {@code problems} 에 더한다. */
    private List<AskSave> placed(McpCaller caller, List<AskSave> saves, List<String> problems) {
        boolean external = judge.originOf(caller, caller.originExecution()).marks().stream().anyMatch(mark -> mark.kind() == Kind.EXTERNAL);
        List<AskSave> placed = new ArrayList<>();
        for (AskSave save : saves) {
            String at = "questions[" + save.question() + "].options[" + save.option() + "].save";
            if (MemorySecrets.present(save.title(), save.content())) {
                problems.add(at + ": 비밀값(신분번호, 계좌와 카드 번호, 비밀번호와 PIN)은 기억하지 않는다");
            }
            CardMemoryPlace place = cardMemories.placeOf(caller.user(), caller.originExecution().agentId(), save.title(), save.collection());
            if (place.refusal() != null) {
                problems.add(at + switch (place.refusal()) {
                    case COLLECTION_NOT_ALLOWED -> ".collection: 이 에이전트가 기억을 남길 수 있는 영역이 아니다";
                    case SAME_TITLES -> ".title: 제목이 같은 기억이 둘 이상이라 어느 것을 바꿀지 정할 수 없다. save 없이 묻고 제목이 겹쳤다고 결과 글에 적는다";
                    case HELD -> ".title: 제목이 같은 기억의 일부가 사용자 프로필과 겹쳐 가려져 있어 카드로 바꿀 수 없다. save 없이 묻고 저장하지 못했다고 결과 글에 적는다";
                });
            }
            placed.add(save.placed(place.area(), external, place.memoryId(), place.revision()));
        }
        return placed;
    }


    private static McpToolResult invalid(List<String> problems) {
        var body = new AskFailure("INVALID_ASK", "질문 카드로 그릴 수 없는 곳이 있다: " + String.join(", ", problems));
        return McpToolResult.failed(body, ToolFailureText.alternative("질문 카드로 그릴 수 없다.",
            "적힌 칸을 고쳐 ask_user 를 다시 부른다. " + RECOMMENDED_IS_SUGGESTION.strip()));
    }


    private static McpToolResult failure(String code, String message, String next) {
        return McpToolResult.failed(new AskFailure(code, message), ToolFailureText.alternative(message, next));
    }
}
