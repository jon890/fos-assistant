package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.chat.conversation.domain.Followed;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.PlanChoice;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.UnreadablePendingMessagesException;
import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 대기 줄 값의 steer 칸(말풍선 번호, 끼우는 중)을 본다(ADR-20261116 / run-steer). */
class PendingMessagesTest {
    private static final Instant NOW = Instant.parse("2026-11-16T00:00:00Z");


    @Test
    @DisplayName("이어 하기로 넣은 글은 합친 질문의 경계에 브리핑 답과 항목을 남기고, 끼우는 중 표시를 바꿔도 지킨다")
    void resumeTravelsToQuestionParts() {
        ResumeRef resume = new ResumeRef(88L, "r1");
        PendingMessages queue = PendingMessages.EMPTY.append("앞 글", NOW).append("이어서 해 줘", NOW, null, resume);
        PendingMessages steered = queue.withSteering(queue.items().getLast().id(), true);

        assertThat(queue.questionParts().resumes()).containsExactly(resume);
        assertThat(queue.questionParts().parts().getFirst().resume()).isNull();
        assertThat(steered.items().getLast().resume()).isEqualTo(resume);
    }


    @Test
    @DisplayName("돌아온 글은 받은 순서대로 줄 앞에 들어가고 번호는 줄의 가장 큰 번호보다 크다")
    void prependsCarriedInOrderWithLargerIds() {
        PendingMessages queue = PendingMessages.EMPTY.append("뒤 글", NOW);
        long existing = queue.items().getFirst().id();

        PendingMessages next = queue.prependCarried(
            List.of(new PendingMessages.Carried(10L, "첫 말풍선", false), new PendingMessages.Carried(11L, "둘째 말풍선", false)), NOW);

        assertThat(next.items()).extracting(PendingMessage::content).containsExactly("첫 말풍선", "둘째 말풍선", "뒤 글");
        assertThat(next.items().get(0).id()).isGreaterThan(existing);
        assertThat(next.items().get(1).id()).isGreaterThan(next.items().get(0).id());
        assertThat(next.carriedMessageIds()).containsExactly(10L, 11L);
        PendingMessages appended = next.append("새 글", NOW);
        assertThat(appended.items().getLast().id()).isGreaterThan(next.items().get(1).id());
    }


    @Test
    @DisplayName("말풍선이 있는 글은 상한과 질문 글에서 빠지고 Hermes 에 보낼 글에는 들어간다")
    void carriedItemsAreNotCountedButMerged() {
        PendingMessages queue = PendingMessages.EMPTY.append("새 글", NOW)
            .prependCarried(List.of(new PendingMessages.Carried(10L, "돌아온 글", false)), NOW);

        assertThat(queue.countable()).isEqualTo(1);
        assertThat(queue.questionText()).isEqualTo("새 글");
        assertThat(queue.merged()).isEqualTo("돌아온 글\n\n새 글");
        assertThat(queue.mergedLength("더")).isEqualTo("새 글\n\n더".length());

        PendingMessages onlyCarried = PendingMessages.EMPTY.prependCarried(
            List.of(new PendingMessages.Carried(10L, "돌아온 글", false)), NOW);
        assertThat(onlyCarried.questionText()).isEmpty();
        assertThat(onlyCarried.mergedLength("더")).isEqualTo(1);
    }


    @Test
    @DisplayName("끼우는 중인 글이 있으면 다음 turn 을 붙잡고 표시를 지우면 풀린다")
    void steeringBlocksNextTurnUntilCleared() {
        PendingMessages queue = PendingMessages.EMPTY.append("글", NOW);
        Long id = queue.items().getFirst().id();

        PendingMessages steering = queue.withSteering(id, true);

        assertThat(steering.blockedBySteering()).isTrue();
        assertThat(steering.withSteering(id, false).blockedBySteering()).isFalse();
        assertThat(queue.blockedBySteering()).isFalse();
    }


    @Test
    @DisplayName("질문 글의 경계는 말풍선이 있는 글을 빼고 줄 순서로 길이와 받은 시각을 내며 길이 합이 질문 글 길이와 맞는다")
    void questionPartsFollowQuestionText() {
        Instant later = NOW.plusSeconds(5);
        PendingMessages queue = PendingMessages.EMPTY.append("창가로", NOW)
            .append("2명\n\n아이 하나 😀", later)
            .prependCarried(List.of(new PendingMessages.Carried(10L, "돌아온 글", false)), NOW);
        List<PendingMessage> fresh = queue.items().stream().filter(item -> !item.carried()).toList();

        SentParts parts = queue.questionParts();

        assertThat(parts.parts()).containsExactly(
            new SentParts.Part(fresh.get(0).id(), "창가로".length(), NOW),
            new SentParts.Part(fresh.get(1).id(), "2명\n\n아이 하나 😀".length(), later));
        int lengths = parts.parts().stream().mapToInt(SentParts.Part::length).sum();
        assertThat(lengths + (parts.parts().size() - 1) * PendingMessages.SEPARATOR.length())
            .isEqualTo(queue.questionText().length());
        assertThat(PendingMessages.EMPTY.prependCarried(List.of(new PendingMessages.Carried(10L, "글", false)), NOW).questionParts())
            .as("새 질문 글이 없으면 경계도 없다")
            .isNull();
    }


    @Test
    @DisplayName("대기 줄의 글 가운데 서버가 카드의 답으로 확인한 글만 어느 카드의 답인지 남기고 보통 답장은 남기지 않는다")
    void questionPartsMarkOnlyConfirmedCardAnswers() {
        PendingMessages queue = PendingMessages.EMPTY
            .append("가게: 시장", NOW, 9L, null, PlanEdit.NONE, TextSource.PERSON, null, false, Followed.of(7L))
            .append("이건 뭐야?", NOW, 9L);

        assertThat(queue.questionParts().parts()).extracting(SentParts.Part::askMessageId).containsExactly(9L, null);
        assertThat(queue.questionParts().parts()).extracting(SentParts.Part::replyMessageId).containsExactly(9L, 9L);
    }


    @Test
    @DisplayName("사람의 말풍선과 함께 가는 카드 글은 새 부탁이라 앞 일을 잇지 않지만, 카드를 띄운 실행 번호는 저장한 뒤에도 남는다")
    void carriedCardKeepsOriginWithoutContinuing() {
        PendingMessages card = PendingMessages.EMPTY.append("다 했어요", NOW, null, null, PlanEdit.NONE, TextSource.CARD, 7L, false);
        assertThat(card.questionParts().continuedExecutionIds()).containsExactly(7L);

        SentParts mixed = SentParts.decode(card.prependCarried(List.of(new PendingMessages.Carried(10L, "그건 빼 줘", false)), NOW).questionParts().encode());

        assertThat(mixed.continuedExecutionIds()).isEmpty();
        assertThat(mixed.parts().getFirst().originExecutionId()).isEqualTo(7L);
    }


    private static PendingMessages judged(PendingMessages queue, int index, PendingJudgment judgment) {
        return queue.withJudgment(queue.items().get(index).id(), judgment, 7L, NOW);
    }


    @Test
    @DisplayName("멈추지 않은 줄은 판단 상태와 상관없이 줄 전체를 이번에 보낸다")
    void unheldQueueSendsEverything() {
        PendingMessages queue = judged(PendingMessages.EMPTY.append("앞 글", NOW).append("뒤 글", NOW), 1, PendingJudgment.CARRY);

        assertThat(queue.nextBatch()).hasSize(2);
        assertThat(queue.merged()).isEqualTo("앞 글\n\n뒤 글");
        assertThat(queue.sendable()).isTrue();
    }


    @Test
    @DisplayName("멈춘 줄은 멈춘 뒤 먼저 보낼 글만 보내고 나머지는 남긴다")
    void heldQueueSendsOnlySendFirst() {
        PendingMessages queue = judged(PendingMessages.EMPTY.append("멈춘 글", NOW).append("그만하고 B 해 줘", NOW), 1, PendingJudgment.SEND_FIRST)
            .withHeld(true);

        assertThat(queue.batchIds()).containsExactly(queue.items().get(1).id());
        assertThat(queue.questionText()).isEqualTo("그만하고 B 해 줘");
        assertThat(queue.questionParts().parts().getFirst().line()).isEqualTo(SteerState.STOPPED);
        assertThat(queue.sendable()).isTrue();
    }


    @Test
    @DisplayName("멈춰 둔 글의 계획 조건은 저장해 두고 먼저 보낼 다른 글의 입력에는 넣지 않는다")
    void heldPlanChoicesStayWithTheirMessage() {
        PendingMessages queue = PendingMessages.EMPTY.append("계획 고치기", NOW, null, null, new PlanEdit(88L, List.of(new PlanChoice("예산", "40만 원"))))
            .append("이 일부터 해 줘", NOW);
        PendingMessages held = judged(queue, 1, PendingJudgment.SEND_FIRST).withHeld(true);

        PendingMessages restored = PendingMessageStore.decode(PendingMessageStore.encode(held));

        assertThat(restored).isEqualTo(held);
        assertThat(restored.questionText()).isEqualTo("이 일부터 해 줘");
        assertThat(restored.planEditSection()).isEmpty();
        assertThat(restored.withHeld(false).planEditSection()).contains("work_id=88", "예산: 40만 원");
    }


    @Test
    @DisplayName("멈춘 줄에 먼저 보낼 글이 없으면 보낼 것이 없다")
    void heldQueueWithoutSendFirstSendsNothing() {
        PendingMessages queue = judged(PendingMessages.EMPTY.append("멈춘 글", NOW), 0, PendingJudgment.LATER).withHeld(true);

        assertThat(queue.nextBatch()).isEmpty();
        assertThat(queue.sendable()).isFalse();
        assertThat(queue.questionParts()).isNull();
    }


    @Test
    @DisplayName("판단 중이거나 멈추는 중인 글이 있으면 대기 글의 차례를 붙잡고, 나중에와 넘기기는 붙잡지 않는다")
    void judgingAndStoppingHoldTheTurn() {
        PendingMessages base = PendingMessages.EMPTY.append("글", NOW);

        assertThat(judged(base, 0, PendingJudgment.JUDGING).blockedBySteering()).isTrue();
        assertThat(judged(base, 0, PendingJudgment.STOPPING).blockedBySteering()).isTrue();
        assertThat(judged(base, 0, PendingJudgment.STOPPING_THEN_SEND).blockedBySteering()).isTrue();
        assertThat(judged(base, 0, PendingJudgment.LATER).blockedBySteering()).isFalse();
        assertThat(judged(base, 0, PendingJudgment.CARRY).blockedBySteering()).isFalse();
    }


    @Test
    @DisplayName("판단하는 사이 답이 끝나 넘긴 글은 질문 조각에 이어서 할게요 한 줄을 단다")
    void carriedJudgmentMarksQuestionPart() {
        PendingMessages queue = judged(PendingMessages.EMPTY.append("보통 글", NOW).append("색은 검정으로", NOW), 1, PendingJudgment.CARRY);

        assertThat(queue.questionParts().parts()).extracting(SentParts.Part::line).containsExactly(null, SteerState.CARRIED_OVER);
    }


    @Test
    @DisplayName("판단 칸만 있는 줄은 버전 1 그대로 칸을 더해 쓰고 같은 값으로 읽는다")
    void judgmentOnlyKeepsVersionOne() {
        PendingMessages queue = judged(PendingMessages.EMPTY.append("글", NOW), 0, PendingJudgment.JUDGING);

        String encoded = PendingMessageStore.encode(queue);

        assertThat(encoded).startsWith("{\"version\":1,").contains("\"judgment\":\"JUDGING\"").contains("\"judgedExecutionId\":7");
        assertThat(PendingMessageStore.decode(encoded)).isEqualTo(queue);
    }


    @Test
    @DisplayName("steer 칸과 나중에 판단이 함께 있는 줄은 버전 2 로 쓴다")
    void steerWithLaterKeepsVersionTwo() {
        PendingMessages queue = judged(PendingMessages.EMPTY.append("글", NOW), 0, PendingJudgment.LATER);
        queue = queue.withSteering(queue.items().getFirst().id(), true);

        String encoded = PendingMessageStore.encode(queue);

        assertThat(encoded).startsWith("{\"version\":2,");
        assertThat(PendingMessageStore.decode(encoded)).isEqualTo(queue);
    }


    @Test
    @DisplayName("멈추는 중이거나 먼저 보낼 글이 있는 줄은 버전 3 으로 쓰고 같은 값으로 읽는다")
    void stoppingUsesVersionThree() {
        for (PendingJudgment judgment : List.of(PendingJudgment.STOPPING, PendingJudgment.STOPPING_THEN_SEND, PendingJudgment.SEND_FIRST)) {
            PendingMessages queue = judged(PendingMessages.EMPTY.append("그만해", NOW), 0, judgment).withHeld(true);

            String encoded = PendingMessageStore.encode(queue);

            assertThat(encoded).as(judgment.name()).startsWith("{\"version\":3,");
            assertThat(PendingMessageStore.decode(encoded)).as(judgment.name()).isEqualTo(queue);
        }
    }


    @Test
    @DisplayName("모르는 판단 값은 보통 글로 보내지 않고 읽지 못한 줄로 본다")
    void unknownJudgmentIsUnreadable() {
        String stored = "{\"version\":3,\"held\":false,\"items\":[{\"id\":1,\"content\":\"그만\",\"createdAt\":\"2026-11-16T00:00:00Z\","
            + "\"judgment\":\"NEW_KIND\"}]}";

        assertThatThrownBy(() -> PendingMessageStore.decode(stored)).isInstanceOf(UnreadablePendingMessagesException.class);
    }


    @Test
    @DisplayName("이번에 보낼 글이 모두 품질 평가의 글일 때만 그 turn 이 평가다")
    void evaluatesOnlyWhenWholeBatchIsEvaluation() {
        PendingMessages evaluation = PendingMessages.EMPTY.append("평가 글", NOW, null, null, PlanEdit.NONE, TextSource.PERSON, null, true);

        assertThat(evaluation.evaluation()).isTrue();
        assertThat(evaluation.append("사람 글", NOW).evaluation()).isFalse();
        assertThat(PendingMessages.EMPTY.evaluation()).isFalse();
        assertThat(PendingMessages.EMPTY.prependCarried(List.of(new PendingMessages.Carried(10L, "돌아온 평가 글", true)), NOW).evaluation())
            .isTrue();
    }


    @Test
    @DisplayName("멈춘 줄에서도 서버가 넣은 마침 글만 먼저 나가고, 표시를 지우면 다른 멈춘 글처럼 기다린다")
    void sendsServerAddedTextFirstFromHeldQueue() {
        PendingMessages held = finish(PendingMessages.EMPTY.append("사람 글", NOW), "마침 글").withHeld(true);

        assertThat(held.nextBatch()).extracting(PendingMessage::content).containsExactly("마침 글");
        assertThat(held.withoutSendFirst(held.ids()).nextBatch()).isEmpty();
    }


    @Test
    @DisplayName("서버가 넣은 글은 먼저 보낸다는 표시를 지운 뒤에도 개수와 길이 상한에 세지 않는다")
    void neverCountsServerAddedText() {
        PendingMessages person = PendingMessages.EMPTY.append("사람 글", NOW);
        PendingMessages both = finish(person, "마침 글");

        for (PendingMessages queue : List.of(both, both.withoutSendFirst(both.ids()))) {
            assertThat(queue.countable()).isEqualTo(1);
            assertThat(queue.mergedLength("새 글")).isEqualTo(person.mergedLength("새 글"));
        }
    }


    @Test
    @DisplayName("이번에 보낼 글이 모두 앞 일을 이을 때만 원래 실행을 주고, 새 요청이 섞이면 비운다")
    void followsOnlyWhenWholeBatchFollows() {
        PendingMessages cards = finish(finish(PendingMessages.EMPTY, "하나"), "둘");

        assertThat(cards.followedExecutionIds()).containsExactly(7L);
        assertThat(cards.append("새 요청", NOW).followedExecutionIds()).isEmpty();
        assertThat(PendingMessages.EMPTY.followedExecutionIds()).isEmpty();
    }


    @Test
    @DisplayName("한 turn 에는 잇는 글을 줄 순서대로 계정이 같은 데까지만 싣고, 새 글은 잇는 글이 없을 때만 싣는다")
    void narrowsBatchToOneAccount() {
        PendingMessages queue = following(following(following(following(PendingMessages.EMPTY.append("새 글", NOW), "공용 1", 1L), "공용 2", 2L), "구독", 10L),
            "공용 3", 3L);
        Function<Long, Boolean> personal = execution -> execution >= 10;

        PendingMessages first = queue.forOneAccount(personal);
        assertThat(first.merged()).isEqualTo("공용 1\n\n공용 2");
        PendingMessages second = queue.without(first.batchIds());
        assertThat(second.forOneAccount(personal).merged()).isEqualTo("구독");
        PendingMessages third = second.without(second.forOneAccount(personal).batchIds());
        assertThat(third.forOneAccount(personal).merged()).isEqualTo("공용 3");
        assertThat(third.without(third.forOneAccount(personal).batchIds()).forOneAccount(personal).merged()).isEqualTo("새 글");
    }


    private static PendingMessages following(PendingMessages queue, String text, Long executionId) {
        return queue.append(text, NOW, null, null, PlanEdit.NONE, TextSource.CARD, executionId, false, Followed.of(executionId));
    }


    private static PendingMessages finish(PendingMessages queue, String text) {
        return queue.append(text, NOW, null, null, PlanEdit.NONE, TextSource.CARD, 7L, false, new Followed(7L, true, true));
    }
}
