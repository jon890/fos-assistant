package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.orchestration.application.dto.WorkSubtaskView;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.infra.SubtaskTexts;
import java.util.List;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.util.ArrayList;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 하위 작업 줄과 결과를 읽는 쪽에 낸다. {@code connector} 의 카드 조회, 맡기기 도구의 조회, 앞 결과 넘기기와 일의 결과 답이 쓴다. 끝난 하위 작업의 결과
 * 글은 앞 결과 넘기기와 결과 답이 같은 규칙을 쓴다(docs/features/agent/multi-task-card/design.md 의 「앞 결과 넘기기」, 「일 하나의 결과 답」).
 */
@Service
@RequiredArgsConstructor
public class WorkViews {

    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskTexts texts;
    private final ExecutionOutputs outputs;
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;


    /** 그 사용자의 그 대화의 줄이다. 일 번호, 순번 순이다. 대화가 요청자의 것인지는 부르는 쪽이 확인했다. */
    public List<WorkSubtaskView> of(Long userId, Long conversationId) {
        return subtasks.findByUserIdAndConversationIdOrderByWorkIdAscSeqAsc(userId, conversationId).stream()
            .map(row -> new WorkSubtaskView(
                row.id(),
                row.workId(),
                row.seq(),
                texts.name(row),
                row.agentId(),
                row.status(),
                row.dependsOn(),
                row.originExecutionId(),
                row.questionMessageId(),
                row.currentExecutionId(),
                row.queuedAt(),
                row.workStoppedAt(),
                row.workFinishedAt()))
            .toList();
    }


    /** 결과 실행의 답과, 그 뒤에 끝난 그 하위 작업 안의 위임 답이다. 결과 실행이 없으면 빈 글이다. */
    String resultOf(DelegatedSubtask subtask) {
        AgentExecution result = subtask.resultExecutionId() == null
            ? null
            : executions.findById(subtask.resultExecutionId()).orElse(null);
        if (result == null) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        parts.add(nonNull(outputs.open(result)));
        for (AgentExecution inside : subtaskExecutions.findSucceededInside(subtask.id())) {
            if (result.finishedAt() != null && inside.finishedAt() != null && inside.finishedAt().isAfter(result.finishedAt())) {
                parts.add(nonNull(outputs.open(inside)));
            }
        }
        return String.join("\n\n", parts);
    }


    /** 결과 글을 상한에서 자르고 잘렸다고 적는다. */
    static String clip(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars) + "\n(앞 작업 결과가 길어 " + maxChars + "자에서 잘랐다)";
    }


    private static String nonNull(String text) {
        return text == null ? "" : text;
    }
}
