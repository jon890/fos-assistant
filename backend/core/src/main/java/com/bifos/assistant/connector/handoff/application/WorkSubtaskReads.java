package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.handoff.application.dto.SubtaskResultView;
import com.bifos.assistant.orchestration.application.WorkViews;
import com.bifos.assistant.runtime.domain.PersonalDataPatterns;
import com.bifos.assistant.runtime.domain.ToolDetailRedactor;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.SubtaskSteps;
import com.bifos.assistant.usage.execution.application.dto.SubtaskStepsView;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 큰 작업 카드 줄 하나의 결과와 작업 과정을 읽는다(docs/features/agent/multi-task-card/design.md 의 「작업 과정과 조작 수」, 스펙 REQ6, REQ12).
 *
 * <p>요청자의 그 대화의 그 일의 줄이 아니면 없는 대화와 같은 {@code CONVERSATION_NOT_FOUND} 다(rule-49). 결과 글은 결과 보기의 서버 가림(스펙
 * DECISION44, DECISION57)처럼 비밀값 규칙과 개인 식별 값 형식에 걸린 부분만 가린다. 작업 과정의 가림은 {@link SubtaskSteps} 가 한다.
 */
@Service
@RequiredArgsConstructor
public class WorkSubtaskReads {

    private final WorkViews views;
    private final SubtaskSteps steps;


    /** 줄의 결과다. 대화가 요청자의 것인지는 부르는 쪽이 확인했다. */
    public SubtaskResultView result(CurrentUser user, Long conversationId, Long workId, Long subtaskId) {
        return views.result(user.id(), conversationId, workId, subtaskId)
            .map(found -> new SubtaskResultView(found.subtaskId(), found.status().name(), mask(found.text())))
            .orElseThrow(WorkSubtaskReads::notFound);
    }


    /** 줄의 작업 과정이다. 대화가 요청자의 것인지는 부르는 쪽이 확인했다. */
    public SubtaskStepsView steps(CurrentUser user, Long conversationId, Long workId, Long subtaskId) {
        if (!views.owns(user.id(), conversationId, workId, subtaskId)) {
            throw notFound();
        }
        return steps.of(user, subtaskId);
    }


    private static String mask(String text) {
        return text == null ? null : PersonalDataPatterns.mask(ToolDetailRedactor.redactPlain(text));
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
    }
}
