package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

/**
 * 평가 문항 하나가 쓰는 대화다. 처음 대화를 열고, 새 대화로 보내는 차례({@link EvalTurn#newConversation()})가 오면 지금 대화를 앞 대화로 돌리고 새로
 * 연다. 열 때마다 도는 문항 줄에 대화 번호를 적어, 끊겨도 비울 대화를 찾게 한다. {@link EvalRunner} 가 문항마다 만든다.
 */
@RequiredArgsConstructor
final class QuestionConversations {

    private final EvalRuns runs;
    private final ChatService chat;
    private final Long runId;
    private final String bundleId;
    private final EvalQuestion question;
    private final CurrentUser evaluation;
    private final Agent primary;
    private final ModelTier tier;
    private final Instant startedAt;
    private final List<Long> setupIds = new ArrayList<>();
    private Conversation conversation;


    /** 새 대화를 열고 그 번호를 돌려준다. 이미 연 대화가 있으면 앞 대화로 돌린다. */
    Long open() {
        if (conversation != null) {
            setupIds.add(conversation.id());
        }
        conversation = chat.startEmpty(evaluation, primary.code());
        runs.record(runId, new ItemResult(bundleId, question.id(), EvalItemStatus.RUNNING, null, List.of(), 0, startedAt, conversation.id(),
            conversation.publicId(), List.of(), question.keepConversation(), setupIds), 0);
        if (tier != null) {
            // 대화의 단계만 바꾼다. 사람 화면의 단계 고르기는 사용자 기본 단계까지 바꿔, 다음 평가와 배포 뒤 확인의 단계가 움직인다.
            chat.chooseTierForTask(conversation.id(), tier);
        }
        return conversation.id();
    }


    /** 판정할 대화, 곧 마지막으로 연 대화의 번호다. */
    Long current() {
        return conversation.id();
    }


    UUID currentPublicId() {
        return conversation.publicId();
    }


    /** 판정할 대화 앞에 쓴 대화의 번호다. 연 순서다. */
    List<Long> setupIds() {
        return List.copyOf(setupIds);
    }
}
