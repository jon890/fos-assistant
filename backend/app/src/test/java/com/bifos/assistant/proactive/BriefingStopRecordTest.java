package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks.Kind;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 브리핑이 빠진 멈춘 일을 목록 끝에 채우고, 끝까지 답한 브리핑에 짚은 일을 적는다(resume-yesterday 스펙 REQ1, REQ3).
 * 멈춘 일을 모으는 쪽은 따로 보고, 여기서는 정해 둔 목록을 넘긴다. 대역 Hermes 가 답한다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class BriefingStopRecordTest extends EventWatchTestSupport {

    private static final Instant STOPPED = Instant.parse("2026-11-02T06:02:00Z");

    @Autowired
    ProactiveCheckService proactiveChecks;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatMessageRepository messages;

    private Agent primary;
    private final Stop login = new Stop("r1", "장보기 주문", "장보기 사이트 로그인", STOPPED, true,
        List.of("action:abc", "ask:12"), "action:abc", 1L, "answer:7");


    @BeforeEach
    void preparePrimary() {
        primary = primaries.make(user, newAgent(user));
        when(connector.readToolGuard(anyString())).thenReturn(true);
    }


    @Test
    @DisplayName("모델이 멈춘 일을 빠뜨리면 마지막 목록 끝에 그 줄을 채우고 브리핑 줄에 같은 열쇠를 적는다")
    void recordsStopsWhenAnswered() throws InterruptedException {
        stub().willAnswer(command -> answer("""
            좋은 아침이에요.
            <result title="일정">
            <item>독서 모임</item>
            </result>
            <result title="소식">
            <item>택배 도착</item>
            </result>"""));

        ProactiveCheck check = start();

        assertThat(stub().received().getLast().input()).contains("멈춘 일", "- r1 | 이름 후보: 장보기 주문");
        ChatMessage answer = roomAnswer();
        var blocks = AnswerBlocks.blocks(answer.content()).stream().filter(block -> block.kind() == Kind.RESULT).toList();
        assertThat(blocks.getFirst().result().items()).extracting(AnswerBlocks.ResultItem::label).containsExactly("독서 모임");
        var last = blocks.getLast().result().items();
        assertThat(last).extracting(AnswerBlocks.ResultItem::label).containsExactly("택배 도착", "장보기 주문");
        assertThat(last.getLast().attributes()).containsEntry("resume", "r1");
        ResumeItems items = checks.findById(check.id()).orElseThrow().resumeItems();
        assertThat(items).isNotNull();
        assertThat(items.items()).singleElement().satisfies(item -> {
            assertThat(item.id()).isEqualTo("r1");
            assertThat(item.stops()).containsExactly("action:abc", "ask:12");
            assertThat(item.work()).isEqualTo("answer:7");
            assertThat(item.stoppedAt()).isEqualTo(STOPPED);
            assertThat(item.resumedAt()).isNull();
        });
    }


    @Test
    @DisplayName("모델이 멈춘 일을 모두 끝났다고 표시하고 [SILENT] 로 답하면 대화에 아무것도 남지 않고, 뺀 일도 짚은 것으로 적는다")
    void recordsDoneStopsWhenSilent() throws InterruptedException {
        stub().willAnswer(command -> answer("<resume-done ids=\"r1\"/>\n[SILENT]"));

        ProactiveCheck check = start();

        ProactiveCheck saved = checks.findById(check.id()).orElseThrow();
        assertThat(saved.outcome()).isEqualTo(CheckOutcome.NOTHING_NEW);
        assertThat(rooms.find(user.id()).stream()
            .flatMap(room -> messages.findByConversationIdOrderByIdAsc(room.id()).stream())
            .filter(message -> message.role() == MessageRole.ASSISTANT)).isEmpty();
        assertThat(saved.resumeItems()).isNotNull();
        assertThat(saved.resumeItems().items()).singleElement()
            .satisfies(item -> assertThat(item.stops()).containsExactly("action:abc", "ask:12"));
    }


    @Test
    @DisplayName("Hermes 가 실패한 브리핑은 짚은 일을 적지 않는다")
    void skipsRecordWhenFailed() throws InterruptedException {
        stub().willFail(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        ProactiveCheck check = start();

        assertThat(checks.findById(check.id()).orElseThrow().resumeItems()).isNull();
    }


    private ProactiveCheck start() throws InterruptedException {
        proactiveChecks.startBriefing(user, primary.code(), List.of(), BriefingContext.EMPTY.withStops(List.of(login)), false,
            check -> {
            });
        awaitIdle();
        return checks.findFirstByUserIdAndAgentIdOrderByIdDesc(user.id(), primary.id()).orElseThrow();
    }


    private ChatMessage roomAnswer() {
        return messages.findByConversationIdOrderByIdAsc(rooms.find(user.id()).orElseThrow().id()).stream()
            .filter(message -> message.role() == MessageRole.ASSISTANT)
            .findFirst()
            .orElseThrow();
    }
}
