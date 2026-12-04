package com.bifos.assistant.orchestration.application;

import com.bifos.assistant.orchestration.application.dto.WorkSubtaskView;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.infra.SubtaskTexts;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 대화의 하위 작업 줄을 카드 조회가 읽는 모양으로 낸다. {@code connector} 의 카드 조회가 쓴다. */
@Service
@RequiredArgsConstructor
public class WorkViews {

    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskTexts texts;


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
}
