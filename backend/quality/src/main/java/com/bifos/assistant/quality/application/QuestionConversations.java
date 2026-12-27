package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.modelchoice.application.EvaluationModelPins;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.model.domain.ModelChoice;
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
    /** 고정한 모델. 있으면 {@code tier} 대신 이 값으로 문항 대화의 모든 실행이 돈다 */
    private final ModelChoice model;
    private final EvaluationModelPins pins;
    private final Instant startedAt;
    private final List<Long> setupIds = new ArrayList<>();
    private Conversation conversation;


    /** 새 대화를 열고 그 번호를 돌려준다. 이미 연 대화가 있으면 앞 대화로 돌린다. */
    Long open() {
        if (conversation != null) {
            setupIds.add(conversation.id());
        }
        // 평가 DB 의 문항 줄이 먼저다. 대화를 연 뒤 번호를 적기 전에 멈추면 대화의 session 에 든 평가 번호로 찾아 지운다
        recordRunning(null);
        conversation = runs.openConversation(runId, question.setup().syntheticStore() != null, () -> chat.startEmpty(evaluation, primary.code()));
        recordRunning(conversation);
        if (model != null) {
            // 그룹 단계표를 바꾸지 않고 이 대화만 고정한다. 문항을 비운 뒤 {@link #release} 가 푼다
            pins.pin(conversation.id(), model);
        } else if (tier != null) {
            // 대화의 단계만 바꾼다. 사람 화면의 단계 고르기는 사용자 기본 단계까지 바꿔, 다음 평가와 배포 뒤 확인의 단계가 움직인다.
            chat.chooseTierForTask(conversation.id(), tier);
        }
        return conversation.id();
    }


    /** @param opened 이 문항이 판정할 대화. 아직 열지 않았으면 null */
    private void recordRunning(Conversation opened) {
        runs.record(runId, new ItemResult(bundleId, question.id(), EvalItemStatus.RUNNING, null, List.of(), 0, startedAt,
            opened == null ? null : opened.id(), opened == null ? null : opened.publicId(), List.of(),
            question.keepConversation(), setupIds, null, question.tag(), null).withDefinitionVersion(question.definitionVersion()));
    }


    /** 문항이 연 모든 대화의 모델 고정을 푼다. 고정하지 않았으면 아무것도 하지 않는다. */
    void release() {
        if (model == null) {
            return;
        }
        setupIds.forEach(pins::release);
        if (conversation != null) {
            pins.release(conversation.id());
        }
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
