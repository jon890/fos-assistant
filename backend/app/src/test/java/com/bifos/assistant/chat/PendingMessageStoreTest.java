package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.Followed;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.PlanEdit;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.UnreadablePendingMessagesException;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 대화 줄의 대기 줄 칸({@code conversation.pending_messages})을 읽고 바꾸는 저장소와 대기 줄 값을 본다(ADR-048).
 *
 * <p>검사들이 H2 를 함께 써서 만든 대화를 앞뒤로 지운다.
 */
@BackendIntegrationTest
class PendingMessageStoreTest {
    private static final Instant NOW = Instant.parse("2026-09-30T00:00:00Z");
    private static final long USER = 7L;

    @Autowired
    PendingMessageStore pendingMessages;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    JdbcTemplate jdbc;

    private Long conversation;
    private Long otherConversation;


    @BeforeEach
    void setUp() {
        conversation = conversations.save(Conversation.startedBy(USER, "대기 줄", null, NOW)).id();
        otherConversation = conversations.save(Conversation.startedBy(USER, "남의 대기 줄", null, NOW)).id();
    }


    @AfterEach
    void tearDown() {
        conversations.deleteAllById(List.of(conversation, otherConversation));
    }


    @Test
    @DisplayName("이어 가는 실행의 번호는 저장한 뒤에도, 보내다 실패해 줄을 멈춘 뒤에도 남는다")
    void keepsFollowedExecutionWhenHeld() {
        PendingMessages queue = pendingMessages.change(conversation, current -> current
            .append("하나", NOW, null, null, PlanEdit.NONE, TextSource.CARD, 7L, false, Followed.of(7L))
            .append("둘", NOW, null, null, PlanEdit.NONE, TextSource.CARD, 8L, false, Followed.of(8L)));
        assertThat(pendingMessages.read(conversation)).isEqualTo(queue);

        pendingMessages.holdIfAnyLeft(conversation, List.of(queue.items().getFirst().id()));

        PendingMessages held = pendingMessages.read(conversation);
        assertThat(held.held()).isTrue();
        assertThat(held.items()).extracting(PendingMessage::followed)
            .containsExactly(Followed.of(7L), Followed.of(8L));
    }


    @Test
    @DisplayName("대기 줄에 저장했다 보낸 카드의 답에는 이어 갈 실행과 어느 카드의 답인지가 모두 남고, 같은 글을 가리킨 보통 답장에는 카드 번호가 없다")
    void keepsAnsweredCardThroughQueue() {
        pendingMessages.change(conversation, current -> current
            .append("가게: 시장", NOW, 9L, null, PlanEdit.NONE, TextSource.PERSON, null, false, Followed.of(7L))
            .append("이건 뭐야?", NOW, 9L));

        PendingMessages read = pendingMessages.read(conversation);
        SentParts sent = SentParts.decode(read.questionParts().encode());

        assertThat(read.items()).extracting(PendingMessage::followed).containsExactly(Followed.of(7L), Followed.NONE);
        assertThat(sent.parts()).extracting(SentParts.Part::askMessageId).containsExactly(9L, null);
        assertThat(sent.parts()).extracting(SentParts.Part::replyMessageId).containsExactly(9L, 9L);
    }


    @Test
    @DisplayName("대화의 대기 글만 넣은 순서로 읽고 저장한 JSON 을 그대로 다시 읽는다")
    void readsOnlyItemsOfConversationInQueuedOrder() {
        queue(conversation, "첫째");
        queue(otherConversation, "남의 글");
        queue(conversation, "둘째");

        PendingMessages queue = pendingMessages.read(conversation);

        assertThat(queue.items()).extracting(PendingMessage::content).containsExactly("첫째", "둘째");
        assertThat(queue.items()).extracting(PendingMessage::createdAt).containsOnly(NOW);
        assertThat(queue.held()).isFalse();
        String stored = jdbc.queryForObject(
            "SELECT pending_messages FROM conversation WHERE id = ?", String.class, conversation);
        assertThat(PendingMessageStore.decode(stored)).isEqualTo(queue);
    }


    @Test
    @DisplayName("글이 가리킨 메시지 번호는 버전을 올리지 않고 그 글에만 쓰고 같은 값으로 읽힌다")
    void encodesReplyMessageIdWithoutNewVersion() {
        PendingMessages plain = PendingMessages.EMPTY.append("가게: 마트", NOW, 42L).append("우산", NOW);
        PendingMessages steered = plain.withSteering(plain.items().getLast().id(), true);

        assertThat(PendingMessageStore.encode(plain)).startsWith("{\"version\":1,").containsOnlyOnce("\"replyMessageId\":42");
        assertThat(PendingMessageStore.decode(PendingMessageStore.encode(plain))).isEqualTo(plain);
        assertThat(PendingMessageStore.encode(steered)).startsWith("{\"version\":2,");
        assertThat(PendingMessageStore.decode(PendingMessageStore.encode(steered))).isEqualTo(steered);
    }


    @Test
    @DisplayName("이어 하기로 넣은 글의 브리핑 답과 항목은 버전을 올리지 않고 그 글에만 쓰고, 깨진 칸은 그 칸만 버리고 줄은 읽힌다")
    void encodesResumeWithoutNewVersion() {
        ResumeRef resume = new ResumeRef(88L, "r1");
        PendingMessages plain = PendingMessages.EMPTY.append("어제 멈춘 일 이어서 해 줘", NOW, null, resume).append("우산", NOW);
        PendingMessages steered = plain.withSteering(plain.items().getLast().id(), true);

        assertThat(PendingMessageStore.encode(plain)).startsWith("{\"version\":1,").containsOnlyOnce("\"resume\":");
        assertThat(PendingMessageStore.decode(PendingMessageStore.encode(plain))).isEqualTo(plain);
        assertThat(PendingMessageStore.decode(PendingMessageStore.encode(steered)).items().getFirst().resume()).isEqualTo(resume);
        PendingMessages broken = PendingMessageStore.decode(
            "{\"version\":1,\"held\":false,\"items\":[{\"id\":1,\"content\":\"글\",\"createdAt\":\"2026-11-16T00:00:00Z\","
                + "\"resume\":{\"messageId\":88}}]}");
        assertThat(broken.items()).singleElement().satisfies(item -> assertThat(item.resume()).isNull());
    }


    @Test
    @DisplayName("대기 글이 없는 대화는 빈 줄을 주고 칸이 비어 있다")
    void readsEmptyQueueForConversationWithoutItems() {
        queue(otherConversation, "남의 글");

        assertThat(pendingMessages.read(conversation)).isEqualTo(PendingMessages.EMPTY);
        assertThat(storedOf(conversation)).isNull();
    }


    @Test
    @DisplayName("멈춘 대화는 보낼 대화에서 빠지고 멈춤을 내리면 다시 들어간다")
    void excludesHeldConversationFromReadyToSendUntilReleased() {
        queue(conversation, "첫째");
        queue(conversation, "둘째");
        queue(otherConversation, "남의 글");

        pendingMessages.hold(conversation, true);

        assertThat(pendingMessages.read(conversation).held()).isTrue();
        assertThat(readyToSend()).as("멈춘 뒤 보낼 대화").containsExactly(otherConversation);

        pendingMessages.hold(conversation, false);

        assertThat(readyToSend()).as("멈춤을 내린 뒤 보낼 대화").containsExactly(conversation, otherConversation);
    }


    @Test
    @DisplayName("멈춘 줄에 더한 글도 멈춘 채로 들어간다")
    void appendsToHeldQueueAsHeld() {
        queue(conversation, "첫째");
        pendingMessages.hold(conversation, true);

        queue(conversation, "둘째");

        assertThat(pendingMessages.read(conversation).held()).isTrue();
        assertThat(readyToSend()).doesNotContain(conversation);
    }


    @Test
    @DisplayName("글을 모두 빼면 칸을 비우고 멈춤도 사라진다")
    void clearsColumnAndHoldWhenLastItemIsRemoved() {
        queue(conversation, "첫째");
        pendingMessages.hold(conversation, true);
        List<Long> ids = pendingMessages.read(conversation).ids();

        pendingMessages.change(conversation, queue -> queue.without(ids));

        assertThat(storedOf(conversation)).isNull();
        queue(conversation, "새 글");
        assertThat(pendingMessages.read(conversation).held()).as("비운 뒤 새로 더한 글").isFalse();
    }


    @Test
    @DisplayName("바꾸다 예외가 나면 저장한 줄을 그대로 둔다")
    void keepsQueueWhenChangeThrows() {
        queue(conversation, "첫째");

        assertThatThrownBy(() -> pendingMessages.change(conversation, queue -> {
            throw new IllegalStateException("바꾸지 않는다");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(pendingMessages.read(conversation).items()).extracting(PendingMessage::content).containsExactly("첫째");
    }


    @Test
    @DisplayName("대기 줄을 비우면 그 대화의 칸만 비운다")
    void clearsOnlyThatConversation() {
        queue(conversation, "첫째");
        queue(otherConversation, "남의 글");

        pendingMessages.clear(conversation);

        assertThat(storedOf(conversation)).isNull();
        assertThat(pendingMessages.read(otherConversation).items()).extracting(PendingMessage::content)
            .containsExactly("남의 글");
    }


    @Test
    @DisplayName("깨진 칸은 빈 줄로 보지 않고 오류로 올리며 보낼 대화에서는 빠진다")
    void refusesBrokenColumn() {
        jdbc.update("UPDATE conversation SET pending_messages = ? WHERE id = ?", "{\"version\":2}", conversation);
        queue(otherConversation, "남의 글");

        assertThatThrownBy(() -> pendingMessages.read(conversation)).isInstanceOf(UnreadablePendingMessagesException.class);
        assertThat(readyToSend()).containsExactly(otherConversation);
    }


    @Test
    @DisplayName("읽어 둔 대화를 고쳐 저장해도 그 사이 바뀐 대기 줄을 덮지 않는다")
    void entitySaveKeepsQueueChangedMeanwhile() {
        Conversation loaded = conversations.findById(conversation).orElseThrow();
        queue(conversation, "첫째");

        loaded.assignNewSession("session-1");
        conversations.saveAndFlush(loaded);

        assertThat(pendingMessages.read(conversation).items()).extracting(PendingMessage::content).containsExactly("첫째");
    }


    @Test
    @DisplayName("보낼 글이 모두 빠졌으면 멈추지 않고 남은 글이 있으면 멈춘다")
    void holdsOnlyWhenSentItemIsLeft() {
        queue(conversation, "첫째");
        List<Long> sent = pendingMessages.read(conversation).ids();
        pendingMessages.change(conversation, queue -> queue.without(sent).append("새 글", NOW.plusMillis(1)));

        assertThat(pendingMessages.holdIfAnyLeft(conversation, sent)).isFalse();
        assertThat(pendingMessages.read(conversation).held()).isFalse();

        List<Long> left = pendingMessages.read(conversation).ids();
        assertThat(pendingMessages.holdIfAnyLeft(conversation, left)).isTrue();
        assertThat(pendingMessages.read(conversation).held()).isTrue();
    }


    @Test
    @DisplayName("두 글을 빈 줄 하나로 잇고 이은 길이가 그 글의 길이와 같다")
    void mergesContentsWithOneBlankLine() {
        PendingMessages queue = PendingMessages.EMPTY.append("첫째", NOW).append("둘째", NOW);

        assertThat(queue.merged()).isEqualTo("첫째\n\n둘째");
        assertThat(queue.mergedLength(null)).isEqualTo("첫째\n\n둘째".length());
        assertThat(queue.mergedLength("셋째")).isEqualTo("첫째\n\n둘째\n\n셋째".length());
    }


    @Test
    @DisplayName("쌓인 글이 없으면 이은 글은 비고 더하는 글의 길이만 센다")
    void countsOnlyAddedWhenNothingIsQueued() {
        assertThat(PendingMessages.EMPTY.merged()).isEmpty();
        assertThat(PendingMessages.EMPTY.mergedLength(null)).isZero();
        assertThat(PendingMessages.EMPTY.mergedLength("셋째")).isEqualTo("셋째".length());
    }


    @Test
    @DisplayName("새 글의 번호는 같은 시각에도 커지고 비운 뒤 더한 글은 앞서 보낸 글의 번호를 받지 않는다")
    void numbersNeverRepeatAfterQueueIsEmptied() {
        PendingMessages queue = PendingMessages.EMPTY.append("첫째", NOW).append("둘째", NOW);
        List<Long> sent = queue.ids();

        PendingMessages later = queue.without(sent).append("셋째", NOW.plusMillis(1));

        assertThat(sent.get(1)).isGreaterThan(sent.get(0));
        assertThat(later.ids()).doesNotContainAnyElementsOf(sent);
    }


    private void queue(Long conversationId, String content) {
        pendingMessages.change(conversationId, queue -> queue.append(content, NOW));
    }


    private List<Long> readyToSend() {
        return pendingMessages.conversationsReadyToSend().stream()
            .filter(id -> id.equals(conversation) || id.equals(otherConversation))
            .toList();
    }


    private String storedOf(Long conversationId) {
        return jdbc.queryForObject("SELECT pending_messages FROM conversation WHERE id = ?", String.class, conversationId);
    }


    @Test
    @DisplayName("steer 칸이 빈 줄은 버전 1 로 쓰고 새 칸 이름도 쓰지 않는다")
    void writesVersionOneWithoutSteerFields() {
        PendingMessages queue = PendingMessages.EMPTY.append("글", NOW);

        String stored = PendingMessageStore.encode(queue);

        assertThat(stored).contains("\"version\":1").doesNotContain("messageId").doesNotContain("steering");
    }


    @Test
    @DisplayName("품질 평가의 글 표시는 저장했다 읽어도 남고, 사람의 글에는 그 칸을 쓰지 않는다")
    void roundTripsEvaluationMark() {
        PendingMessages queue = PendingMessages.EMPTY.append("평가 글", NOW, null, null, PlanEdit.NONE, TextSource.PERSON, null, true);

        String stored = PendingMessageStore.encode(queue);

        assertThat(stored).contains("\"evaluation\":true");
        assertThat(PendingMessageStore.decode(stored)).isEqualTo(queue);
        assertThat(PendingMessageStore.encode(PendingMessages.EMPTY.append("사람 글", NOW))).doesNotContain("evaluation");

        // 평가가 누른 「다시 시도」 는 단추 표시와 평가 표시를 함께 갖는다
        PendingMessages pressed = PendingMessages.EMPTY.append("다시 해 줘", NOW, null, null, PlanEdit.NONE, TextSource.BUTTON, null, true);
        assertThat(PendingMessageStore.decode(PendingMessageStore.encode(pressed))).isEqualTo(pressed);
    }


    @Test
    @DisplayName("말풍선 번호나 끼우는 중 표시가 있으면 버전 2 로 쓰고 그대로 다시 읽는다")
    void roundTripsVersionTwoWithSteerFields() {
        PendingMessages queue = PendingMessages.EMPTY.append("새 글", NOW)
            .prependCarried(List.of(new PendingMessages.Carried(31L, "돌아온 글", false)), NOW)
            .withHeld(true);
        queue = queue.withSteering(queue.items().getLast().id(), true);

        String stored = PendingMessageStore.encode(queue);
        PendingMessages read = PendingMessageStore.decode(stored);

        assertThat(stored).contains("\"version\":2");
        assertThat(read).isEqualTo(queue);
        assertThat(read.items().getFirst().messageId()).isEqualTo(31L);
        assertThat(read.items().getLast().steering()).isTrue();
    }


    @Test
    @DisplayName("모르는 버전은 빈 줄로 보지 않고 오류로 올린다")
    void rejectsUnknownVersion() {
        String stored = "{\"version\":4,\"held\":false,\"items\":[{\"id\":1,\"content\":\"글\",\"createdAt\":\"2026-09-30T00:00:00Z\"}]}";

        assertThatThrownBy(() -> PendingMessageStore.decode(stored)).isInstanceOf(UnreadablePendingMessagesException.class);
    }
}
