package com.bifos.assistant.orchestration.subtask.application.dto;

import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import java.util.List;

/**
 * 맡기기 도구가 비서에게 돌려주는 하위 작업 줄 하나다(docs/features/agent/multi-task-card/design.md 의 「맡기는 도구」).
 *
 * @param agentCode 맡은 에이전트의 code. 에이전트를 찾지 못하면 null
 * @param after 먼저 끝나야 하는 하위 작업 번호
 * @param executionId 지금(마지막) 실행. 아직 시작하지 않았으면 null
 * @param result 끝난 줄의 결과 글. 다른 에이전트가 쓴 글이라 감싼 채다. 끝나지 않았거나 결과를 싣지 않으면 null
 * @param asking 답을 기다리는 질문의 이름과 묻는 까닭(docs/features/agent/delegated-ask/design.md 의 「비서 쪽에 보이는 것」). 맡은 에이전트가 쓴 글이라 감싼
 * 채다. 기다리는 질문이 없으면 null
 * @param paymentClosed 결과를 함께 준 실패한 줄에서 사용자가 이번 지시의 결제를 끝냄이나 그만둠으로 닫았는가. 다시 맡기라는 안내를 뺄 때 쓴다
 * @param purchase 주문서를 열거나 사 달라고 맡긴 줄인가. 누르지 못한 구매 단추의 안내를 고를 때 쓴다
 * @param purchaseBlocked 구매를 맡기지 않은 줄이 구매 단추를 막은 채 실패했는가. 그 까닭으로는 다시 맡기지 말라는 안내를 붙일 때 쓴다
 */
public record WorkLine(
    Long subtaskId, Long workId, String name, String agentCode, SubtaskStatus status, List<Long> after, Long executionId, String result,
    String asking, boolean paymentClosed, boolean purchase, boolean purchaseBlocked) {

    public WorkLine {
        after = List.copyOf(after);
    }
}
