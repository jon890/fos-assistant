package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.chat.conversation.application.MessagePages;
import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.chat.conversation.application.dto.MessageSlice;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 대화 기록을 단위 30개씩 고르는지 본다(chat-paging 스펙 REQ1, REQ2, REQ5, 설계 「인터페이스와 데이터」). */
@BackendIntegrationTest
class MessagePagesTest {

    private static final AtomicLong NUMBERS = new AtomicLong(System.nanoTime() % 1_000_000_000L);

    @Autowired
    MessagePages pages;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AppUserRepository users;

    private AppUser owner;


    @BeforeEach
    void setUp() {
        String email = "paging-" + UUID.randomUUID() + "@example.com";
        owner = users.save(AppUser.of(email, "아빠", 1L, UserRole.MEMBER));
    }


    @Test
    @DisplayName("알림 줄과 말풍선이 섞인 대화의 최근 30개는 알림 줄도 하나씩 세고 질문으로 시작하면 정확히 30개다")
    void latestCountsNoticesAsUnits() {
        Long id = conversation();
        List<ChatMessage> all = new ArrayList<>();
        for (int i = 0; i < 14; i++) {
            all.addAll(lines(id, "QAN"));
        }

        MessageSlice slice = pages.read(id, MessageCursor.LATEST);

        assertThat(slice.messages()).extracting(ChatMessage::id).containsExactlyElementsOf(idsOf(all.subList(12, 42)));
        assertThat(slice.hasOlder()).isTrue();
        assertThat(slice.hasNewer()).isFalse();
    }


    @Test
    @DisplayName("30개의 맨 앞이 답이면 그 질문까지 함께 오고 30개에 세지 않는다")
    void latestStartsAtQuestionWhenBoundaryHitsAnswer() {
        Long id = conversation();
        List<ChatMessage> all = new ArrayList<>(lines(id, "QA".repeat(20) + "Q"));

        MessageSlice slice = pages.read(id, MessageCursor.LATEST);

        assertThat(slice.messages()).hasSize(31);
        assertThat(slice.messages().getFirst().id()).isEqualTo(all.get(10).id());
        assertThat(slice.hasOlder()).isTrue();
    }


    @Test
    @DisplayName("30개의 맨 앞이 steer 말풍선이면 그 turn 의 질문까지 함께 온다")
    void steerIsNotStart() {
        Long id = conversation();
        List<ChatMessage> all = new ArrayList<>(lines(id, "QA".repeat(5) + "QTA" + "QA".repeat(14)));

        MessageSlice slice = pages.read(id, MessageCursor.LATEST);

        assertThat(slice.messages()).hasSize(31);
        assertThat(slice.messages().getFirst().id()).isEqualTo(all.get(10).id());
    }


    @Test
    @DisplayName("조용한 예약 묶음은 경계가 지시에 걸려도 답에 걸려도 시작 알림 줄부터 온다")
    void quietScheduledBundleStartsAtNotice() {
        Long atAnswer = conversation();
        List<ChatMessage> answerCase = lines(atAnswer, "QA".repeat(5) + "SQA" + "QA".repeat(14) + "N");
        Long atInstruction = conversation();
        List<ChatMessage> instructionCase = lines(atInstruction, "QA".repeat(5) + "SQA" + "QA".repeat(14));

        MessageSlice answer = pages.read(atAnswer, MessageCursor.LATEST);
        MessageSlice instruction = pages.read(atInstruction, MessageCursor.LATEST);

        assertThat(answer.messages()).hasSize(32);
        assertThat(answer.messages().getFirst().id()).isEqualTo(answerCase.get(10).id());
        assertThat(instruction.messages()).hasSize(31);
        assertThat(instruction.messages().getFirst().id()).isEqualTo(instructionCase.get(10).id());
    }


    @Test
    @DisplayName("before 를 거듭하면 같은 줄이 두 번 오지 않고 모두 모으면 전체 기록이며 끝에서 hasOlder 가 거짓이다")
    void beforeWalksWholeHistoryWithoutDuplicates() {
        Long id = conversation();
        List<ChatMessage> all = lines(id, "QAN".repeat(23) + "Q");
        Set<Long> seen = new HashSet<>();
        MessageSlice slice = pages.read(id, MessageCursor.LATEST);
        int requests = 1;
        collect(seen, slice);
        while (slice.hasOlder()) {
            slice = pages.read(id, MessageCursor.before(slice.messages().getFirst().id()));
            assertThat(slice.hasNewer()).isTrue();
            collect(seen, slice);
            requests++;
        }

        assertThat(seen).containsExactlyInAnyOrderElementsOf(idsOf(all));
        assertThat(requests).isEqualTo(3);
        assertThat(slice.messages().getFirst().id()).isEqualTo(all.getFirst().id());
    }


    @Test
    @DisplayName("after 는 그 번호 뒤의 가장 오래된 30개를 시작 줄을 더하지 않고 준다")
    void afterReadsOldestNewerUnits() {
        Long id = conversation();
        List<ChatMessage> all = lines(id, "QA".repeat(40));

        MessageSlice slice = pages.read(id, MessageCursor.after(all.get(10).id()));

        assertThat(slice.messages()).extracting(ChatMessage::id).containsExactlyElementsOf(idsOf(all.subList(11, 41)));
        assertThat(slice.hasOlder()).isTrue();
        assertThat(slice.hasNewer()).isTrue();
    }


    @Test
    @DisplayName("다시 생성한 답은 앞 버전을 모두 함께 담고 30개에 세지 않는다. 앞 버전 사이에 알림 줄이 끼어도 질문까지 온다")
    void versionChainComesTogether() {
        Long id = conversation();
        List<ChatMessage> head = lines(id, "QA".repeat(5) + "QA");
        ChatMessage first = head.getLast();
        lines(id, "N".repeat(30));
        ChatMessage second = messages.save(HistoricalChatMessages.regeneratedAnswer(id, "둘째 답", NUMBERS.incrementAndGet(), first.id(), Instant.now()));
        ChatMessage third = messages.save(HistoricalChatMessages.regeneratedAnswer(id, "셋째 답", NUMBERS.incrementAndGet(), second.id(), Instant.now()));

        MessageSlice slice = pages.read(id, MessageCursor.LATEST);

        assertThat(slice.messages()).extracting(ChatMessage::id).contains(first.id(), second.id(), third.id());
        assertThat(slice.messages().getFirst().id()).isEqualTo(head.get(10).id());
        assertThat(slice.messages()).hasSize(34);
    }


    @Test
    @DisplayName("around 는 그 단위와 앞 15개, 뒤 14개를 주고 앞 버전 번호를 주면 마지막 버전을 가운데에 둔다")
    void aroundCentersOnLastVersion() {
        Long id = conversation();
        List<ChatMessage> before = lines(id, "QA".repeat(30) + "Q");
        ChatMessage old = messages.save(ChatMessage.fromAssistant(id, "옛 답", NUMBERS.incrementAndGet(), Instant.now()));
        ChatMessage latest = messages.save(HistoricalChatMessages.regeneratedAnswer(id, "새 답", NUMBERS.incrementAndGet(), old.id(), Instant.now()));
        lines(id, "QA".repeat(30));

        MessageSlice byOld = pages.read(id, MessageCursor.around(old.id()));
        MessageSlice byExecution = pages.read(id, MessageCursor.aroundExecution(old.executionId()));

        // 앞 15개와 가운데 답을 포함한 뒤 15개에 가운데 답의 앞 버전이 더해진다.
        assertThat(byOld.messages()).hasSize(31);
        assertThat(byOld.messages().getFirst().id()).isEqualTo(before.get(46).id());
        assertThat(byOld.messages()).extracting(ChatMessage::id).contains(old.id(), latest.id());
        assertThat(byOld.hasOlder()).isTrue();
        assertThat(byOld.hasNewer()).isTrue();
        assertThat(byExecution.messages()).extracting(ChatMessage::id).containsExactlyElementsOf(
            byOld.messages().stream().map(ChatMessage::id).toList());
    }


    @Test
    @DisplayName("다른 대화의 메시지 번호나 그 대화에 답이 없는 실행 번호를 커서로 주면 MESSAGE_NOT_FOUND 다")
    void foreignCursorIsNotFound() {
        Long mine = conversation();
        lines(mine, "QA");
        Long other = conversation();
        List<ChatMessage> others = lines(other, "QA");

        for (MessageCursor cursor : List.of(
            MessageCursor.before(others.getFirst().id()),
            MessageCursor.after(others.getFirst().id()),
            MessageCursor.around(others.getLast().id()),
            MessageCursor.aroundExecution(others.getLast().executionId()))) {
            assertThatThrownBy(() -> pages.read(mine, cursor))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MESSAGE_NOT_FOUND));
        }
    }


    @Test
    @DisplayName("빈 대화와 짧은 대화는 있는 것만 주고 더 묻지 않게 한다")
    void shortConversation() {
        Long empty = conversation();
        Long small = conversation();
        lines(small, "QAN");

        assertThat(pages.read(empty, MessageCursor.LATEST)).isEqualTo(new MessageSlice(List.of(), false, false));
        MessageSlice slice = pages.read(small, MessageCursor.LATEST);
        assertThat(slice.messages()).hasSize(3);
        assertThat(slice.hasOlder()).isFalse();
    }


    private Long conversation() {
        return conversations.save(Conversation.startedBy(owner.id(), "나눠 받기", null, Instant.now())).id();
    }


    /** Q 사용자, A 답, N 알림 줄, S 끼어들지 않은 SYSTEM 줄, T steer 말풍선을 차례로 저장한다. */
    private List<ChatMessage> lines(Long conversationId, String pattern) {
        List<ChatMessage> saved = new ArrayList<>();
        Instant now = Instant.now();
        for (char kind : pattern.toCharArray()) {
            ChatMessage line = switch (kind) {
                case 'Q' -> ChatMessage.fromUser(conversationId, owner.id(), "질문", now);
                case 'A' -> ChatMessage.fromAssistant(conversationId, "답", NUMBERS.incrementAndGet(), now);
                case 'N' -> ChatMessage.fromNotification(conversationId, "알림", NUMBERS.incrementAndGet(), now);
                case 'S' -> ChatMessage.fromSystem(conversationId, "예약 작업을 시작해요", now);
                case 'T' -> ChatMessage.fromSteer(conversationId, owner.id(), "끼운 말", NUMBERS.incrementAndGet(), SteerState.DELIVERED, null, now);
                default -> throw new IllegalArgumentException(String.valueOf(kind));
            };
            saved.add(messages.save(line));
        }
        return saved;
    }


    private static List<Long> idsOf(List<ChatMessage> lines) {
        return lines.stream().map(ChatMessage::id).toList();
    }


    private static void collect(Set<Long> seen, MessageSlice slice) {
        slice.messages().forEach(message -> assertThat(seen.add(message.id())).as("중복 %s", message.id()).isTrue());
    }
}
