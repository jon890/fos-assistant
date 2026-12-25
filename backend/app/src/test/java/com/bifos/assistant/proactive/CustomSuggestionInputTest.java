package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.ScheduleInput;
import com.bifos.assistant.task.application.dto.TaskInput;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.taskcatalog.application.SuggestionCards;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * 비서의 제안이 본인의 지난 부탁과 이미 맡긴 일을 받는지, 지난 부탁과 공개 정보의 근거를 어떻게 저장하는지 대역 Hermes 로 본다
 * (docs/features/proactive/custom-suggestion/spec.md 의 REQ1, REQ2, REQ9). 무엇을 고를지는 모델이 정해 여기서 보지 않는다. 기준 시각은 2026-11-02 월요일
 * 09:00(서울)이고 모든 값은 합성이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
@OverrideProperties("assistant.task-catalog.suggestions.enabled=true")
@ExtendWith(OutputCaptureExtension.class)
class CustomSuggestionInputTest extends ProactiveTestSupport {

    private static final String BIKE = "주말에 자전거 수리점 알아봐야지";

    @Autowired
    SuggestionCards cards;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    TaskService tasks;

    @Autowired
    BriefingSchedules briefings;

    private FinishedWorkFixture fixture;
    private CurrentUser user;
    private Agent primary;
    private Conversation room;


    @BeforeEach
    void prepareWorks() {
        when(connector.readToolGuard(anyString())).thenReturn(true);
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        user = newUser();
        primary = primaries.make(user, newAgent(user));
        room = fixture.room(user, primary, clock.instant().minus(Duration.ofDays(20)));
        answers();
    }


    @AfterEach
    void clearWorks() {
        jdbc.update("DELETE FROM connector_action WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM follow_up WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM delegated_subtask WHERE user_id = ?", user.id());
    }


    @Test
    @DisplayName("부탁이 하나뿐이어도 입력에 들고, 같은 그룹의 다른 사용자가 보낸 부탁과 그 대화 제목은 들지 않는다")
    void readsOnlyOwnSingleAsk() throws Exception {
        ask(user, primary, room, BIKE, clock.instant().minus(Duration.ofDays(2)));
        CurrentUser family = newUser();
        assertThat(family.groupId()).as("같은 가족 그룹이다").isEqualTo(user.groupId());
        Agent theirs = primaries.make(family, newAgent(family));
        Conversation elsewhere = conversations.save(Conversation.startedBy(family.id(), "가족의 비밀 선물", theirs.id(), clock.instant()));
        ask(family, theirs, elsewhere, "선물 가게 찾아 줘", clock.instant().minus(Duration.ofDays(1)));
        fixture.followUp(family, elsewhere, null, "가족의 열린 할 일", "OPEN", null);

        try {
            String input = open();

            assertThat(section(input, "지난 부탁")).isEqualTo("a1 2026-10-31 토 09:00 " + BIKE);
            assertThat(input).doesNotContain("비밀 선물", "선물 가게", "가족의 열린 할 일");
        } finally {
            jdbc.update("DELETE FROM follow_up WHERE user_id = ?", family.id());
        }
    }


    @Test
    @DisplayName("진행 중인 일, 사람을 기다리는 일, 열린 할 일, 예약 작업, 시작한 제안의 제목이 저마다의 구역에 있다. 비서가 제안만 한 할 일은 열린 할 일이 아니다")
    void listsEveryEntrustedBranch() throws Exception {
        answers(card("이사 견적 비교해 드릴게요", "public:moving-season@2026-11"));
        open();
        cards.start(user, cards.state(user).cards().getFirst().id());
        Instant at = clock.instant();
        AgentExecution asked = ask(user, primary, room, "제주 숙소 찾아 줘", at.minusSeconds(3600));
        fixture.delegation(asked, primary, at.minusSeconds(3000), null, ExecutionStatus.RUNNING);
        AgentExecution stopped = ask(user, primary, room, "두유 주문해 줘", at.minusSeconds(7200));
        fixture.handoff(stopped, at.minusSeconds(7100), null, null);
        fixture.followUp(user, room, null, "세탁소 들르기", "OPEN", null);
        fixture.followUp(user, room, null, "받아들이지 않은 할 일", "PROPOSED", null);
        UUID paused = tasks.create(user, new TaskInput("주간 날씨", "날씨를 알린다", new ScheduleInput(TriggerType.CRON, "0 8 * * 1", null, null),
            ConversationMode.NEW_PER_RUN, null, null, null)).task().publicId();
        tasks.pause(user, paused);
        clock.set(at.plus(Duration.ofDays(1)));

        String input = open();

        assertThat(section(input, "이미 맡긴 일: 진행 중인 일")).as("제목 없이 맡긴 일은 그 일을 연 질문이다").isEqualTo("- 제주 숙소 찾아 줘");
        assertThat(section(input, "이미 맡긴 일: 사람을 기다리는 일")).isEqualTo("- 두유 주문해 줘");
        assertThat(section(input, "이미 맡긴 일: 열린 할 일")).isEqualTo("- 세탁소 들르기");
        assertThat(section(input, "이미 맡긴 일: 예약 작업")).isEqualTo("- 주간 날씨 (멈춤)");
        assertThat(section(input, "지난 제안")).isEqualTo("- 이사 견적 비교해 드릴게요 (근거 public:moving-season@2026-11, 사용자가 시작함)");
    }


    @Test
    @DisplayName("부탁이 하나뿐이고 만든 예약 작업이 없어도, 켜진 아침 브리핑이 하는 일과 함께 예약 작업에 있다")
    void listsActiveBriefingWithSingleAsk() throws Exception {
        briefings.ensure(user.id());
        ask(user, primary, room, BIKE, clock.instant().minus(Duration.ofDays(2)));

        String input = open();

        assertThat(section(input, "지난 부탁")).isEqualTo("a1 2026-10-31 토 09:00 " + BIKE);
        assertThat(section(input, "이미 맡긴 일: 예약 작업"))
            .isEqualTo("- 아침 브리핑: 아침마다 연결한 서비스(일정, 할 일, 메일 등)에서 오늘 볼 것을 모아 알린다");
    }


    @Test
    @DisplayName("끝난 일은 지난 부탁과 같은 30일치가 끝난 날과 함께 있다. 맡겨서 끝난 일은 그 일을 연 질문이 제목이고, 실패와 그만둠은 그렇게 적는다")
    void listsFinishedWorksOfSameWindowAsAsks() throws Exception {
        Instant now = clock.instant();
        Instant old = now.minus(Duration.ofDays(20));
        AgentExecution done = ask(user, primary, room, "부산 숙소 비교해 줘\n조건은 바다 근처야", old);
        fixture.delegation(done, primary, old.plusSeconds(1), old.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        AgentExecution failed = ask(user, primary, room, "이불 세탁 맡길 곳 찾아 줘", old.plus(Duration.ofDays(1)));
        fixture.delegation(failed, primary, old.plus(Duration.ofDays(1)).plusSeconds(1), old.plus(Duration.ofDays(1)).plusSeconds(100),
            ExecutionStatus.FAILED);
        fixture.followUp(user, room, null, "치과 예약하기", "DROPPED", now.minus(Duration.ofDays(25)));
        fixture.followUp(user, room, null, "40일 전에 끝난 일", "DONE", now.minus(Duration.ofDays(40)));

        String input = open();

        assertThat(section(input, "최근 끝난 일")).isEqualTo("""
                - 이불 세탁 맡길 곳 찾아 줘 (2026-10-14, 실패)
                - 부산 숙소 비교해 줘 (2026-10-13)
                - 치과 예약하기 (2026-10-08, 그만둠)""");
        assertThat(section(input, "지난 부탁")).contains("부산 숙소 비교해 줘", "이불 세탁 맡길 곳 찾아 줘");
    }


    @Test
    @DisplayName("여러 단계로 맡겨 끝난 일은 일 이름이 없으면 첫 단계의 이름이 제목이다")
    void namesTitlelessWorkByFirstStep() throws Exception {
        Instant old = clock.instant().minus(Duration.ofDays(3));
        AgentExecution asked = ask(user, primary, room, "주말 여행 좀 챙겨 줘", old);
        DelegatedSubtask line = subtasks.save(DelegatedSubtask.waiting(null, 0, "suggest-" + UUID.randomUUID(), user.id(), room.id(),
            asked.id(), null, primary.id(), "강릉 숙소 검색", "강릉 숙소를 찾아 줘", List.of(), "fos-" + UUID.randomUUID(), null, old));
        jdbc.update("UPDATE delegated_subtask SET work_id = id, status = 'STOPPED', work_stopped_at = ? WHERE id = ?",
            Timestamp.from(old.plusSeconds(90)), line.id());

        assertThat(section(open(), "최근 끝난 일")).isEqualTo("- 강릉 숙소 검색 (2026-10-30, 그만둠)");
    }


    @Test
    @DisplayName("사용자가 거절한 승인은 그만둠, 답하지 않아 만료된 승인은 기한 지남으로 끝난 일에 있다")
    void separatesExpiredApprovalFromRejected() throws Exception {
        Instant now = clock.instant();
        AgentExecution asked = ask(user, primary, room, "메일 보내고 문서도 써 줘", now.minus(Duration.ofDays(5)));
        fixture.action(asked, "gmail", "send_mail", "WRITE", "REJECTED", now.minus(Duration.ofDays(4)), null);
        fixture.action(asked, "notion", "write_page", "WRITE", "EXPIRED", now.minus(Duration.ofDays(3)), null);

        assertThat(section(open(), "최근 끝난 일").lines()).satisfiesExactly(
            line -> assertThat(line).as("무엇을 하려던 승인인지 그 부탁으로 안다").endsWith(": 메일 보내고 문서도 써 줘 (2026-10-30, 기한 지남)"),
            line -> assertThat(line).endsWith(": 메일 보내고 문서도 써 줘 (2026-10-29, 그만둠)"));
    }


    @Test
    @DisplayName("지운 대화에서 맡겨 끝난 일은 그 질문의 글을 입력에 넣지 않는다")
    void hidesQuestionOfDeletedConversation() throws Exception {
        Instant old = clock.instant().minus(Duration.ofDays(3));
        AgentExecution done = ask(user, primary, room, "지운 대화의 부탁", old);
        fixture.delegation(done, primary, old.plusSeconds(1), old.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE conversation SET deleted_at = ? WHERE id = ?", Timestamp.from(clock.instant()), room.id());

        String input = open();

        assertThat(section(input, "최근 끝난 일")).as("일은 남고 글은 없다").endsWith("맡긴 일 (2026-10-30)");
        assertThat(input).doesNotContain("지운 대화의 부탁");
    }


    @Test
    @DisplayName("지난 부탁의 근거는 메시지 번호로 저장해 번호가 밀린 다음 날에도 숨긴 채이고, 입력에 없는 번호를 댄 카드는 버린다. 지난 제안에는 오늘의 번호로 보인다")
    void keepsAskBasisAcrossDays(CapturedOutput output) throws Exception {
        ask(user, primary, room, BIKE, clock.instant().minus(Duration.ofDays(2)));
        Long asked = messages.findByConversationIdOrderByIdAsc(room.id()).getFirst().id();
        answers(card("자전거 수리점 알아봐 드릴게요", "ask:a1"), card("없는 부탁 카드", "ask:a9"));
        open();

        SuggestedCard first = cards.state(user).cards().getFirst();
        assertThat(cards.state(user).cards()).hasSize(1);
        assertThat(first.basis()).isEqualTo("ask:" + asked);
        assertThat(first.repeat()).as("예약 카드가 아니다").isFalse();
        assertThat(output.getAll()).contains("ASK_UNKNOWN=1");
        cards.hide(user, first.id(), "req-1");

        ask(user, primary, room, "화분 물 주는 간격 알려 줘", clock.instant());
        clock.set(clock.instant().plus(Duration.ofDays(1)));
        answers(card("자전거 수리점 찾아 드릴게요", "ask:a2"), card("화분 물 주기 정리해 드릴게요", "ask:a1"));

        assertThat(section(open(), "지난 제안")).isEqualTo("- 자전거 수리점 알아봐 드릴게요 (근거 ask:a2, 사용자가 숨김)");
        assertThat(cards.state(user).cards()).extracting(SuggestedCard::title).containsExactly("화분 물 주기 정리해 드릴게요");
    }


    @Test
    @DisplayName("빼 줘 뒤에 다시 보여 달라고 하면 두 말과 빼 달라고 말한 날이 함께 입력에 들고, 모델이 같은 부탁을 근거로 고른 카드가 남는다")
    void excludedAskReturnsAfterAskingAgain() throws Exception {
        ask(user, primary, room, BIKE, clock.instant().minus(Duration.ofDays(2)));
        answers(card("자전거 수리점 알아봐 드릴게요", "ask:a1"));
        open();
        String id = cards.state(user).cards().getFirst().id();
        LocalDate excluded = LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul"));
        cards.exclude(user, id);
        assertThat(cards.state(user).cards()).isEmpty();

        ask(user, primary, room, "「자전거 수리점 알아봐 드릴게요」 같은 제안은 빼 줘", clock.instant());
        ask(user, primary, room, "자전거 제안 다시 보여 줘", clock.instant().plus(Duration.ofHours(1)));
        clock.set(clock.instant().plus(Duration.ofDays(1)));
        answers(card("자전거 수리점 찾아 드릴게요", "ask:a3"));

        String input = open();
        assertThat(section(input, "지난 제안")).isEqualTo("- 자전거 수리점 알아봐 드릴게요 (근거 ask:a3, 사용자가 " + excluded + "에 빼 달라고 말함)");
        assertThat(section(input, "지난 부탁")).contains("같은 제안은 빼 줘", "자전거 제안 다시 보여 줘");
        assertThat(cards.state(user).cards()).extracting(SuggestedCard::id).containsExactly(id);
    }


    /** 그날 제안 실행을 열고 모델에 준 입력을 돌려준다. */
    private String open() throws InterruptedException {
        cards.prepare(user);
        awaitIdle();
        return ((StubHermesRunsClient)hermes).received().getLast().input();
    }


    /** 사람이 보내 답을 연 글과 그 실행이다. */
    private AgentExecution ask(CurrentUser owner, Agent agent, Conversation conversation, String text, Instant at) {
        ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), text, at));
        AgentExecution run = fixture.root(owner, agent, conversation, at, at.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE agent_execution SET question_message_id = ?, from_unattended_work = FALSE WHERE id = ?", question.id(), run.id());
        return executions.findById(run.id()).orElseThrow();
    }


    private void answers(String... shown) {
        String output = "<task-suggestions>{\"cards\": [" + String.join(",", shown) + "], \"skipped\": []}</task-suggestions>";
        ((StubHermesRunsClient)hermes).willAnswer(command -> answer(output));
    }


    private static String card(String title, String basis) {
        return "{\"title\": \"" + title + "\", \"evidence\": \"지난 주말에 말씀하셨어요\", \"why\": \"미루면 잊기 쉬워요\", \"offer\": \"알려 주시면 찾아볼게요\","
            + " \"goal\": \"지난번에 말한 일을 정리해 줘\", \"steps\": [\"조건 정하기\", \"찾아보기\"], \"category\": \"life\", \"basis\": \"" + basis + "\"}";
    }


    /** 입력에서 그 구역이 감싼 줄이다. */
    private static String section(String input, String title) {
        String body = input.substring(input.indexOf("\n\n" + title + "\n") + title.length() + 3);
        String wrapped = body.substring(body.indexOf("<external-data>\n") + "<external-data>\n".length());
        return wrapped.substring(0, wrapped.indexOf("</external-data>")).strip();
    }
}
