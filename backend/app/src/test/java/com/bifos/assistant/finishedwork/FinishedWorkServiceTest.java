package com.bifos.assistant.finishedwork;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.shared.contract.common.MessageFile;
import com.bifos.assistant.shared.contract.common.MessageFileType;
import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.finishedwork.application.service.FinishedWorkService;
import com.bifos.assistant.memory.userprofile.application.UserProfileService;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.shared.contract.chat.FinishedItem;
import com.bifos.assistant.shared.contract.chat.FinishedKindView;
import com.bifos.assistant.shared.contract.chat.FinishedLine;
import com.bifos.assistant.shared.contract.chat.FinishedStateView;
import com.bifos.assistant.shared.contract.chat.FinishedWorkView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 7일 범위의 완료한 일(docs/features/chat/todo-screen/spec.md 의 REQ3, REQ4, REQ5 서버 부분, docs/features/agent/work-tree/spec.md 의 REQ7,
 * REQ10 서버 부분). 시계는 한국 시각 12월 4일 정오다.
 */
@BackendIntegrationTest
class FinishedWorkServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-04T03:00:00Z");
    /** 한국 시각 11월 28일 0시. 범위의 첫 순간이다. */
    private static final Instant FROM = Instant.parse("2026-11-27T15:00:00Z");

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    TestClock clock;

    @Autowired
    FinishedWorkService service;

    @Autowired
    ExecutionQuestions questions;

    @Autowired
    AnswerTexts answers;

    @Autowired
    UserProfileService profiles;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = fixture.agent(owner, "쇼핑 도우미");
        room = fixture.room(owner, agent, FROM.minusSeconds(86400));
    }


    @Test
    @DisplayName("범위는 한국 시각 11월 28일 0시부터다. 11월 27일 23:59 에 닫은 할 일은 없고 11월 28일 0시에 닫은 할 일은 있다")
    void rangeStartsAtServiceMidnight() {
        UUID inside = fixture.followUp(owner, null, null, "범위 첫 순간", "DONE", FROM);
        fixture.followUp(owner, null, null, "범위 앞", "DONE", FROM.minusSeconds(60));

        FinishedWorkView view = service.list(owner, null);

        assertThat(view.today()).isEqualTo(LocalDate.parse("2026-12-04"));
        assertThat(view.from()).isEqualTo(LocalDate.parse("2026-11-28"));
        assertThat(view.items()).extracting(FinishedItem::key).containsExactly("follow-up:" + inside);
        assertThat(view.items().getFirst().day()).isEqualTo(LocalDate.parse("2026-11-28"));
    }


    @Test
    @DisplayName("맡긴 일, 할 일, 승인한 일, 비서가 한 일이 상태와 함께 끝난 시각 내림차순으로 나오고 펼친 내용과 갈 곳을 갖는다")
    void fourKindsWithStates() {
        Instant t = FROM.plusSeconds(86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        fixture.answer(room, answer, "## 결과\n**운동화 세 켤레**를 찾았어요. 가장 싼 건 5.5만 원이에요.", t.plusSeconds(4));
        AgentExecution done = fixture.delegation(answer, agent, t.plusSeconds(1), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        AgentExecution failed = fixture.delegation(answer, agent, t.plusSeconds(2), t.plusSeconds(110), ExecutionStatus.SUCCEEDED);
        fixture.failWith(failed, "HERMES_TIMEOUT");
        AgentExecution stopped = fixture.delegation(answer, agent, t.plusSeconds(3), t.plusSeconds(120), ExecutionStatus.CANCELLED);
        UUID kept = fixture.followUp(owner, room, answer, "우유 사기", "DONE", t.plusSeconds(200));
        UUID dropped = fixture.followUp(owner, null, null, "병원 예약", "DROPPED", t.plusSeconds(210));
        UUID sent = fixture.action(answer, "gmail", "send_mail", "WRITE", "SUCCEEDED", t.plusSeconds(290), t.plusSeconds(300));
        UUID failedAction = fixture.action(answer, "notion", "write_page", "WRITE", "FAILED", t.plusSeconds(300), t.plusSeconds(310));
        UUID unknownAction = fixture.action(answer, "calendar", "add_event", "WRITE", "UNKNOWN", t.plusSeconds(310), t.plusSeconds(320));
        // 결과 모름은 주인이 확인해야 완료한 일에 든다(work-tree 설계 「대기와 완료의 경계」)
        fixture.acknowledge(unknownAction, t.plusSeconds(320));
        UUID wrote = fixture.workLog(answer, room.publicId(), "SEND", "hook:a", "Gmail에서 메일 보내기를 했다", "DONE", t.plusSeconds(400));
        fixture.workLog(answer, room.publicId(), "WRITE", "hook:b", "Notion 에 쓰기를 했다", "FAILED", t.plusSeconds(410));
        fixture.workLog(answer, room.publicId(), "BROWSER", "hook:c", "화면을 눌렀다", "UNKNOWN", t.plusSeconds(420));

        Map<String, FinishedItem> items = byKey(service.list(owner, null));

        assertThat(service.list(owner, null).items()).extracting(FinishedItem::key).containsExactly(
            "logs:" + wrote, "approval:" + unknownAction, "approval:" + failedAction,
            "approval:" + sent, "follow-up:" + dropped, "follow-up:" + kept, "task:" + stopped.id(), "task:" + failed.id(),
            "task:" + done.id());
        assertState(items.get("task:" + done.id()), FinishedKindView.TASK, FinishedStateView.DONE);
        assertThat(items.get("task:" + done.id()).detail().result()).isEqualTo("운동화 세 켤레를 찾았어요.");
        assertThat(items.get("task:" + done.id()).agent().name()).isEqualTo("쇼핑 도우미");
        assertThat(items.get("task:" + done.id()).title()).isNull();
        assertThat(items.get("task:" + done.id()).chat()).satisfies(chat -> {
            assertThat(chat.conversationId()).isEqualTo(room.publicId());
            assertThat(chat.executionId()).isEqualTo(answer.id());
            assertThat(chat.card()).isEqualTo("task:" + done.id());
        });
        assertState(items.get("task:" + failed.id()), FinishedKindView.TASK, FinishedStateView.FAILED);
        assertThat(items.get("task:" + failed.id()).detail().errorCode()).isEqualTo("HERMES_TIMEOUT");
        assertState(items.get("task:" + stopped.id()), FinishedKindView.TASK, FinishedStateView.DROPPED);
        assertState(items.get("follow-up:" + kept), FinishedKindView.FOLLOW_UP, FinishedStateView.DONE);
        assertThat(items.get("follow-up:" + kept).chat().executionId()).isEqualTo(answer.id());
        assertState(items.get("follow-up:" + dropped), FinishedKindView.FOLLOW_UP, FinishedStateView.DROPPED);
        assertThat(items.get("follow-up:" + dropped).chat()).isNull();
        assertState(items.get("approval:" + sent), FinishedKindView.APPROVAL, FinishedStateView.DONE);
        assertState(items.get("approval:" + failedAction), FinishedKindView.APPROVAL, FinishedStateView.FAILED);
        assertState(items.get("approval:" + unknownAction), FinishedKindView.APPROVAL, FinishedStateView.UNKNOWN);
        assertThat(items.get("approval:" + unknownAction).detail().acknowledgeNotice()).isEqualTo("ACTION");
        assertThat(items.get("approval:" + sent).detail().acknowledgeNotice()).isNull();
        assertThat(items.get("approval:" + sent).chat().executionId()).isEqualTo(answer.id());
        // 한 답에서 한 쓰기 셋은 한 줄이고, 실패가 섞이면 줄도 실패다(todo-screen 스펙 DECISION25).
        FinishedItem writes = items.get("logs:" + wrote);
        assertState(writes, FinishedKindView.AGENT, FinishedStateView.FAILED);
        assertThat(writes.title()).isEqualTo("운동화 세 켤레를 찾았어요.");
        assertThat(writes.finishedAt()).isEqualTo(t.plusSeconds(420));
        assertThat(writes.detail().target()).isNull();
        assertThat(writes.detail().ask()).isNull();
        assertThat(writes.chat().executionId()).isEqualTo(answer.id());
        assertThat(writes.detail().lines()).extracting(FinishedLine::title, FinishedLine::target, FinishedLine::state).containsExactly(
            tuple("메일 보내기", "Gmail", FinishedStateView.DONE),
            tuple("Notion 에 쓰기", "Gmail", FinishedStateView.FAILED),
            tuple("화면을 눌렀다", "Gmail", FinishedStateView.UNKNOWN));
    }


    @Test
    @DisplayName("비서가 한 일의 제목은 부른 이름과 대답 말을 뗀 답의 첫 문장이고, 펼치면 그 답을 시작한 사람의 부탁과 쓰기 줄이 있다")
    void writeTitleAndAsk() {
        profiles.resetForEvaluation(owner.id(), List.of(), List.of(), Map.of(UserProfileField.NAME, "지수"));
        Instant t = FROM.plusSeconds(86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(50), ExecutionStatus.SUCCEEDED);
        ask(answer, fixture.said(room, owner, "허니플로는 케이크 전문점이야.\n분류 좀 해줘", t));
        fixture.answer(room, answer, "응, 지수야! 허니플로 36,000원을 카페 & 간식으로 바꿨어. 더 바꿀 게 있어?", t.plusSeconds(49));
        UUID write = fixture.workLog(answer, room.publicId(), "WRITE", "hook:t1", "Gmail에서 지출 기록 수정을 했다", "DONE", t.plusSeconds(30));

        assertThat(service.list(owner, null).items()).singleElement().satisfies(item -> {
            assertThat(item.key()).isEqualTo("log:" + write);
            assertThat(item.title()).isEqualTo("허니플로 36,000원을 카페 & 간식으로 바꿨어.");
            assertThat(item.detail().ask()).isEqualTo("허니플로는 케이크 전문점이야. 분류 좀 해줘");
            assertThat(item.detail().lines()).extracting(FinishedLine::title, FinishedLine::target)
                .containsExactly(tuple("지출 기록 수정", "Gmail"));
        });
    }


    @Test
    @DisplayName("맡긴 일의 제목은 맡길 때 저장한 이름이고 실패해도 같다. 이름이 없으면 비어 있고, 결과 문장은 부른 이름과 대답 말을 뗀다")
    void taskTitleIsStoredName() {
        profiles.resetForEvaluation(owner.id(), List.of(), List.of(), Map.of(UserProfileField.NAME, "지수"));
        Instant t = FROM.plusSeconds(86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        fixture.answer(room, answer, "응, 지수야! 운동화 세 켤레를 찾았어.", t.plusSeconds(4));
        AgentExecution named = fixture.delegation(answer, agent, t.plusSeconds(1), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        fixture.title(named, "운동화 찾기");
        AgentExecution failed = fixture.delegation(answer, agent, t.plusSeconds(2), t.plusSeconds(110), ExecutionStatus.SUCCEEDED);
        fixture.failWith(failed, "HERMES_TIMEOUT");
        fixture.title(failed, "두유 주문");
        AgentExecution unnamed = fixture.delegation(answer, agent, t.plusSeconds(3), t.plusSeconds(120), ExecutionStatus.SUCCEEDED);

        assertThat(service.list(owner, null).items()).extracting(FinishedItem::key, FinishedItem::title, item -> item.detail().result())
            .containsExactly(
                tuple("task:" + unnamed.id(), null, "운동화 세 켤레를 찾았어."),
                tuple("task:" + failed.id(), "두유 주문", null),
                tuple("task:" + named.id(), "운동화 찾기", "운동화 세 켤레를 찾았어."));
    }


    @Test
    @DisplayName("이름과 결과 문장이 없는 실패 카드도 원래 질문을 제목으로 읽고 저장한 실패 까닭을 갖는다")
    void unnamedFailedTaskUsesOriginalAsk() {
        Instant t = FROM.plusSeconds(86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        ask(answer, fixture.said(room, owner, "청구서 세 건을 조회해 줘", t));
        fixture.answer(room, answer, "로그인 제한으로 청구서 조회를 마치지 못했어요.", t.plusSeconds(4));
        AgentExecution delegated = fixture.delegation(answer, agent, t.plusSeconds(1), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        fixture.failWith(delegated, "HERMES_RUN_TIMEOUT");

        assertThat(service.list(owner, null).items()).singleElement().satisfies(item -> {
            assertThat(item.key()).isEqualTo("task:" + delegated.id());
            assertThat(item.title()).isEqualTo("청구서 세 건을 조회해 줘");
            assertThat(item.state()).isEqualTo(FinishedStateView.FAILED);
            assertThat(item.detail().errorCode()).isEqualTo("HERMES_RUN_TIMEOUT");
            // 다른 맡긴 일의 결과일 수 있는 처음 답을 이 카드의 실패 까닭으로 쓰지 않는다.
            assertThat(item.detail().result()).isNull();
        });
    }


    @Test
    @DisplayName("답이 없거나 실패해도 같은 부탁을 묶고 개별 동작을 제목에 쓰지 않는다. 단추가 넣은 글은 부탁한 말에 보이지 않는다")
    void writeWithoutSentence() {
        Instant t = FROM.plusSeconds(86400);
        AgentExecution failed = fixture.root(owner, agent, room, t, t.plusSeconds(50), ExecutionStatus.SUCCEEDED);
        fixture.failWith(failed, "HERMES_TIMEOUT");
        ask(failed, fixture.said(room, owner, "메일 두 통 보내줘", t));
        fixture.answer(room, failed, "보내다가 멈췄어요.", t.plusSeconds(49));
        fixture.workLog(failed, room.publicId(), "SEND", "hook:f1", "첫 메일을 보냈다", "DONE", t.plusSeconds(10));
        fixture.workLog(failed, room.publicId(), "SEND", "hook:f2", "둘째 메일을 보냈다", "UNKNOWN", t.plusSeconds(20));
        AgentExecution broken = fixture.root(owner, agent, room, t.plusSeconds(100), t.plusSeconds(150), ExecutionStatus.SUCCEEDED);
        ChatMessage brokenAsk = fixture.said(room, owner, "못 읽는 부탁", t.plusSeconds(100));
        ask(broken, brokenAsk);
        ChatMessage brokenAnswer = fixture.answer(room, broken, "못 읽는 답", t.plusSeconds(149));
        jdbc.update("UPDATE chat_message SET content = ? WHERE id IN (?, ?)", "v1.깨진.암호문", brokenAsk.id(), brokenAnswer.id());
        fixture.workLog(broken, room.publicId(), "SEND", "hook:b1", "셋째 메일을 보냈다", "DONE", t.plusSeconds(120));
        AgentExecution pressed = fixture.root(owner, agent, room, t.plusSeconds(200), t.plusSeconds(250), ExecutionStatus.SUCCEEDED);
        ChatMessage button = fixture.said(room, owner, "이어서 해 줘", t.plusSeconds(200));
        jdbc.update("UPDATE chat_message SET sent_parts = ? WHERE id = ?",
            SentParts.of(TextSource.BUTTON, "이어서 해 줘", t.plusSeconds(200)).encode(), button.id());
        ask(pressed, button);
        fixture.workLog(pressed, room.publicId(), "SEND", "hook:p1", "넷째 메일을 보냈다", "DONE", t.plusSeconds(220));

        List<FinishedItem> items = service.list(owner, null).items();
        assertThat(items).extracting(FinishedItem::title, FinishedItem::state, item -> item.detail().ask())
            .containsExactly(
                tuple(null, FinishedStateView.DONE, null),
                tuple(null, FinishedStateView.DONE, null),
                tuple("메일 두 통 보내줘", FinishedStateView.UNKNOWN, "메일 두 통 보내줘"));
        assertThat(items.getLast().detail().lines()).extracting(FinishedLine::title, FinishedLine::state)
            .containsExactly(tuple("첫 메일을 보냈다", FinishedStateView.DONE), tuple("둘째 메일을 보냈다", FinishedStateView.UNKNOWN));
    }


    @Test
    @DisplayName("같은 질문 메시지의 재시도는 서로 다른 실행이어도 한 줄이고, 같은 글의 별개 질문은 따로 남는다")
    void retryOfSameQuestion() {
        Instant t = FROM.plusSeconds(86400);
        ChatMessage question = fixture.said(room, owner, "메일 확인해 줘", t);
        AgentExecution first = fixture.root(owner, agent, room, t, t.plusSeconds(50), ExecutionStatus.SUCCEEDED);
        ask(first, question);
        fixture.failWith(first, "HERMES_TIMEOUT");
        UUID firstWrite = fixture.workLog(first, room.publicId(), "BROWSER", "hook:a1", "화면을 눌렀다", "FAILED", t.plusSeconds(10));
        AgentExecution retry = fixture.root(owner, agent, room, t.plusSeconds(70), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        ask(retry, question);
        fixture.answer(room, retry, "메일을 확인했어요.", t.plusSeconds(99));
        fixture.workLog(retry, room.publicId(), "BROWSER", "hook:a2", "화면을 눌렀다", "DONE", t.plusSeconds(90));
        AgentExecution another = fixture.root(owner, agent, room, t.plusSeconds(130), t.plusSeconds(150), ExecutionStatus.SUCCEEDED);
        ask(another, fixture.said(room, owner, "메일 확인해 줘", t.plusSeconds(130)));
        UUID otherWrite = fixture.workLog(another, room.publicId(), "BROWSER", "hook:b1", "화면을 눌렀다", "DONE", t.plusSeconds(140));

        List<FinishedItem> items = service.list(owner, null).items();
        assertThat(items).extracting(FinishedItem::key, FinishedItem::title)
            .containsExactly(tuple("log:" + otherWrite, "메일 확인해 줘"), tuple("logs:" + firstWrite, "메일 확인해 줘"));
        assertThat(items.getLast().chat().executionId()).isEqualTo(retry.id());
        assertThat(items.getLast().state()).isEqualTo(FinishedStateView.FAILED);
        assertThat(items.getLast().detail().lines()).extracting(FinishedLine::state)
            .containsExactly(FinishedStateView.FAILED, FinishedStateView.DONE);
    }


    @Test
    @DisplayName("로그인 뒤 이어 간 같은 부탁은 한 줄이고 같은 글의 다른 부탁은 따로 남는다")
    void continuesOriginalQuestion() {
        Instant t = FROM.plusSeconds(86400);
        ChatMessage question = fixture.said(room, owner, "청구서 확인해 줘", t);
        AgentExecution first = fixture.root(owner, agent, room, t, t.plusSeconds(50), ExecutionStatus.SUCCEEDED);
        ask(first, question);
        UUID firstWrite = fixture.workLog(first, room.publicId(), "BROWSER", "hook:login1", "로그인 단추를 눌렀다", "FAILED", t.plusSeconds(10));
        AgentExecution continued = fixture.root(owner, agent, room, t.plusSeconds(70), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        questions.continueFrom(continued.id(), first.id());
        fixture.answer(room, continued, "청구서를 확인했어요.", t.plusSeconds(99));
        fixture.workLog(continued, room.publicId(), "BROWSER", "hook:login2", "화면을 눌렀다", "DONE", t.plusSeconds(90));
        AgentExecution another = fixture.root(owner, agent, room, t.plusSeconds(130), t.plusSeconds(150), ExecutionStatus.SUCCEEDED);
        ask(another, fixture.said(room, owner, "청구서 확인해 줘", t.plusSeconds(130)));
        UUID otherWrite = fixture.workLog(another, room.publicId(), "BROWSER", "hook:login3", "화면을 눌렀다", "DONE", t.plusSeconds(140));

        List<FinishedItem> items = service.list(owner, null).items();
        assertThat(items).extracting(FinishedItem::key, FinishedItem::title)
            .containsExactly(tuple("log:" + otherWrite, "청구서 확인해 줘"), tuple("logs:" + firstWrite, "청구서 확인해 줘"));
        assertThat(items.getLast().chat().executionId()).isEqualTo(continued.id());
        assertThat(items.getLast().state()).isEqualTo(FinishedStateView.FAILED);
        assertThat(items.getLast().detail().lines()).extracting(FinishedLine::state)
            .containsExactly(FinishedStateView.FAILED, FinishedStateView.DONE);
    }


    @Test
    @DisplayName("원래 질문이 다른 사람이나 대화에 있으면 이어 가기 제목으로 쓰지 않는다")
    void refusesForeignQuestion() {
        Instant t = FROM.plusSeconds(86400);
        CurrentUser stranger = fixture.user();
        Agent strangerAgent = fixture.agent(stranger, "다른 비서");
        Conversation strangerRoom = fixture.room(stranger, strangerAgent, t);
        ChatMessage foreign = fixture.said(strangerRoom, stranger, "다른 사람의 글", t);
        AgentExecution first = fixture.root(owner, agent, room, t, t.plusSeconds(30), ExecutionStatus.SUCCEEDED);
        ask(first, foreign);
        AgentExecution continued = fixture.root(owner, agent, room, t.plusSeconds(40), t.plusSeconds(60), ExecutionStatus.FAILED);
        questions.continueFrom(continued.id(), first.id());
        UUID write = fixture.workLog(continued, room.publicId(), "BROWSER", "hook:foreign", "화면을 눌렀다", "FAILED", t.plusSeconds(50));

        FinishedItem item = byKey(service.list(owner, null)).get("log:" + write);
        assertThat(item.title()).isNull();
        assertThat(item.detail().ask()).isNull();
    }


    @Test
    @DisplayName("자정을 넘긴 한 답의 쓰기는 날짜마다 한 줄이다")
    void writesSplitByDay() {
        Instant midnight = FROM.plusSeconds(2 * 86400);
        AgentExecution answer = fixture.root(owner, agent, room, midnight.minusSeconds(60), midnight.plusSeconds(60),
            ExecutionStatus.SUCCEEDED);
        fixture.answer(room, answer, "정리했어요.", midnight.plusSeconds(59));
        UUID early = fixture.workLog(answer, room.publicId(), "WRITE", "hook:n1", "썼다", "DONE", midnight.minusSeconds(1));
        UUID late = fixture.workLog(answer, room.publicId(), "WRITE", "hook:n2", "썼다", "DONE", midnight);

        assertThat(service.list(owner, null).items()).extracting(FinishedItem::key, FinishedItem::title)
            .containsExactly(tuple("log:" + late, "정리했어요."), tuple("log:" + early, "정리했어요."));
    }


    @Test
    @DisplayName("예약 작업 아래 쓰기와 카드, 점검 대화의 쓰기, 셸과 비밀값, 확인 중, 기다리는 승인, 받기 전 제안은 없다. 예약 작업 카드 안에서 사람이 승인한 줄은 승인한 일이다")
    void excluded() {
        Instant t = FROM.plusSeconds(2 * 86400);
        AgentExecution scheduled = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        fixture.unattended(scheduled);
        AgentExecution scheduledChild = fixture.delegation(scheduled, agent, t.plusSeconds(1), t.plusSeconds(100),
            ExecutionStatus.SUCCEEDED);
        fixture.workLog(scheduled, room.publicId(), "SEND", "hook:s1", "예약 작업이 보냈다", "DONE", t.plusSeconds(10));
        fixture.workLog(scheduledChild, room.publicId(), "WRITE", "hook:s2", "예약 작업 자식이 썼다", "DONE", t.plusSeconds(50));
        UUID approvedByPerson = fixture.action(scheduledChild, "gmail", "send_mail", "WRITE", "SUCCEEDED", t.plusSeconds(60),
            t.plusSeconds(70));
        Conversation check = fixture.checkRun(owner, agent, t);
        AgentExecution checkRun = fixture.root(owner, agent, check, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        fixture.workLog(checkRun, check.publicId(), "WRITE", "hook:c1", "살펴보기가 썼다", "DONE", t.plusSeconds(10));
        AgentExecution answer = fixture.root(owner, agent, room, t.plusSeconds(200), t.plusSeconds(205), ExecutionStatus.SUCCEEDED);
        fixture.workLog(answer, room.publicId(), "SHELL", "hook:x1", "셸", "DONE", t.plusSeconds(210));
        fixture.workLog(answer, room.publicId(), "SECRET", "hook:x2", "비밀값", "DONE", t.plusSeconds(210));
        fixture.workLog(answer, room.publicId(), "WRITE", "hook:x3", "확인 중", null, null);
        fixture.action(answer, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        fixture.followUp(owner, room, answer, "받기 전 제안", "PROPOSED", null);

        assertThat(service.list(owner, null).items()).extracting(FinishedItem::key).containsExactly("approval:" + approvedByPerson);
    }


    @Test
    @DisplayName("승인 카드로 한 쓰기는 승인한 일 한 줄이고, 같은 답의 같은 도구 승인 둘은 대상 이름을 가진 한 줄로 묶이며 하나가 실패면 묶음도 실패다")
    void approvalOnceAndGroups() {
        Instant t = FROM.plusSeconds(3 * 86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        UUID first = fixture.action(answer, "gmail", "send_mail", "WRITE", "SUCCEEDED", t.plusSeconds(10), t.plusSeconds(20));
        fixture.workLog(answer, room.publicId(), "SEND", "connector-card:" + first, "Gmail에서 메일 보내기를 했다", "DONE",
            t.plusSeconds(20));
        UUID second = fixture.action(answer, "gmail", "send_mail", "WRITE", "FAILED", t.plusSeconds(25), t.plusSeconds(30));
        UUID other = fixture.action(answer, "gmail", "archive_mail", "WRITE", "SUCCEEDED", t.plusSeconds(35), t.plusSeconds(40));

        FinishedWorkView view = service.list(owner, null);

        assertThat(view.items()).extracting(FinishedItem::key).containsExactly("approval:" + other, "approvals:" + first);
        FinishedItem group = byKey(view).get("approvals:" + first);
        assertThat(group.state()).isEqualTo(FinishedStateView.FAILED);
        assertThat(group.finishedAt()).isEqualTo(t.plusSeconds(30));
        assertThat(group.detail().members()).extracting(member -> member.actionId()).containsExactly(first, second);
        // 대상 이름은 대화의 묶음 카드가 보이는 첫 인자 값이다(todo-screen 설계 「펼친 내용(PR1)」).
        assertThat(group.detail().members()).extracting(member -> member.label()).containsOnly("a@example.com");
    }


    @Test
    @DisplayName("끝난 맡긴 일 안의 쓰기와 승인은 그 줄을 펼치면 보이고 따로 줄이 없다. 실행 중인 맡긴 일 안의 쓰기는 아직 어디에도 없다")
    void insideTaskCards() {
        Instant t = FROM.plusSeconds(4 * 86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        AgentExecution finished = fixture.delegation(answer, agent, t.plusSeconds(1), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        fixture.workLog(finished, room.publicId(), "SEND", "hook:in1", "Gmail에서 메일 보내기를 했다", "DONE", t.plusSeconds(50));
        fixture.action(finished, "notion", "write_page", "WRITE", "SUCCEEDED", t.plusSeconds(60), t.plusSeconds(70));
        AgentExecution running = fixture.delegation(answer, agent, t.plusSeconds(2), null, ExecutionStatus.RUNNING);
        fixture.workLog(running, room.publicId(), "WRITE", "hook:in2", "진행 중에 썼다", "DONE", t.plusSeconds(60));

        FinishedWorkView view = service.list(owner, null);

        assertThat(view.items()).extracting(FinishedItem::key).containsExactly("task:" + finished.id());
        assertThat(view.items().getFirst().detail().lines())
            .extracting(FinishedLine::kind, FinishedLine::state)
            .containsExactly(
                tuple(FinishedKindView.AGENT, FinishedStateView.DONE),
                tuple(FinishedKindView.APPROVAL, FinishedStateView.DONE));
    }


    @Test
    @DisplayName("범위 첫날 전에 시작해 범위 안에 끝난 맡긴 일은 범위 앞의 쓰기와 승인도 펼친 줄에 담는다. 범위 앞의 따로 줄은 없다")
    void taskStartedBeforeRange() {
        Instant before = FROM.minusSeconds(3600);
        AgentExecution answer = fixture.root(owner, agent, room, before, before.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        AgentExecution delegated = fixture.delegation(answer, agent, before.plusSeconds(1), FROM.plusSeconds(3600),
            ExecutionStatus.SUCCEEDED);
        fixture.workLog(delegated, room.publicId(), "SEND", "hook:early", "Gmail에서 메일 보내기를 했다", "DONE", before.plusSeconds(60));
        fixture.action(delegated, "notion", "write_page", "WRITE", "SUCCEEDED", before.plusSeconds(100), before.plusSeconds(120));
        fixture.workLog(answer, room.publicId(), "SEND", "hook:old", "범위 앞에 보냈다", "DONE", before.plusSeconds(4));

        FinishedWorkView view = service.list(owner, null);

        assertThat(view.items()).extracting(FinishedItem::key).containsExactly("task:" + delegated.id());
        assertThat(view.items().getFirst().detail().lines()).extracting(FinishedLine::kind)
            .containsExactly(FinishedKindView.AGENT, FinishedKindView.APPROVAL);
    }


    @Test
    @DisplayName("사람이 맡긴 일이 끝난 뒤 비서가 결과를 받아 이어서 한 쓰기는 비서가 한 일 줄이다")
    void writeInResultTurn() {
        Instant t = FROM.plusSeconds(6 * 86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        AgentExecution delegated = fixture.delegation(answer, agent, t.plusSeconds(1), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        AgentExecution resultTurn = fixture.root(owner, agent, room, t.plusSeconds(110), t.plusSeconds(130), ExecutionStatus.SUCCEEDED);
        UUID write = fixture.workLog(resultTurn, room.publicId(), "SEND", "hook:r1", "Gmail에서 메일 보내기를 했다", "DONE",
            t.plusSeconds(120));

        assertThat(service.list(owner, null).items()).extracting(FinishedItem::key)
            .containsExactly("log:" + write, "task:" + delegated.id());
    }


    @Test
    @DisplayName("지운 대화의 할 일과 쓰기도 나오지만 대화에서 보기 갈 곳이 없다. 다른 사용자의 기록은 나오지 않는다")
    void deletedConversationAndOtherUsers() {
        Instant t = FROM.plusSeconds(5 * 86400);
        Conversation archived = fixture.archive(owner, agent, t);
        AgentExecution old = fixture.root(owner, agent, archived, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        UUID followUp = fixture.followUp(owner, archived, old, "지운 대화의 할 일", "DONE", t.plusSeconds(10));
        UUID write = fixture.workLog(old, archived.publicId(), "SEND", "hook:d1", "보냈다", "DONE", t.plusSeconds(20));
        ask(old, fixture.said(archived, owner, "지운 대화의 부탁", t));
        fixture.answer(archived, old, "지운 대화의 답이에요.", t.plusSeconds(4));
        fixture.delete(archived, t.plusSeconds(30));
        CurrentUser stranger = fixture.user();
        Agent strangerAgent = fixture.agent(stranger, "남의 비서");
        Conversation foreign = fixture.room(stranger, strangerAgent, t);
        AgentExecution foreignAnswer = fixture.root(stranger, strangerAgent, foreign, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        fixture.delegation(foreignAnswer, strangerAgent, t.plusSeconds(1), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        fixture.followUp(stranger, foreign, foreignAnswer, "남의 할 일", "DONE", t.plusSeconds(10));
        fixture.action(foreignAnswer, "gmail", "send_mail", "WRITE", "SUCCEEDED", t.plusSeconds(20), t.plusSeconds(30));
        fixture.workLog(foreignAnswer, foreign.publicId(), "SEND", "hook:f1", "남이 보냈다", "DONE", t.plusSeconds(40));

        FinishedWorkView view = service.list(owner, null);

        assertThat(view.items()).extracting(FinishedItem::key).containsExactly("log:" + write, "follow-up:" + followUp);
        assertThat(view.items()).allSatisfy(item -> assertThat(item.chat()).isNull());
        // 지운 대화의 답과 부탁은 읽지 않는다(todo-screen 스펙 DECISION25).
        assertThat(view.items().getFirst().title()).isNull();
        assertThat(view.items().getFirst().detail().lines()).extracting(FinishedLine::title).containsExactly("보냈다");
        assertThat(view.items().getFirst().detail().ask()).isNull();
    }


    @Test
    @DisplayName("사람이 거절한 승인과 만료 승인은 그만둠, 확인한 실행하지 못한 승인은 까닭 코드를 가진 실패이고 확인 전 줄, 새 카드가 닫은 줄, 원고 바뀜, 확인하지 않은 결과 모름은 없다")
    void endedApprovals() {
        Instant t = FROM.plusSeconds(86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        UUID declined = fixture.action(answer, "gmail", "send_mail", "WRITE", "REJECTED", t.plusSeconds(10), null);
        UUID expired = fixture.action(answer, "notion", "write_page", "WRITE", "EXPIRED", t.plusSeconds(20), null);
        UUID policy = fixture.action(answer, "calendar", "add_event", "WRITE", "REJECTED", t.plusSeconds(30), null);
        fixture.refuse(policy, "policy_denied", t.plusSeconds(40));
        UUID waiting = fixture.action(answer, "drive", "upload", "WRITE", "REJECTED", t.plusSeconds(30), null);
        fixture.refuse(waiting, "hidden_args", null);
        UUID replaced = fixture.action(answer, "drive", "rename", "WRITE", "REJECTED", t.plusSeconds(30), null);
        fixture.refuse(replaced, "replaced", null);
        UUID stale = fixture.action(answer, "blog", "save", "WRITE", "REJECTED", t.plusSeconds(30), null);
        fixture.refuse(stale, "draft_stale", null);
        fixture.action(answer, "bank", "transfer", "WRITE", "UNKNOWN", t.plusSeconds(30), t.plusSeconds(35));

        Map<String, FinishedItem> items = byKey(service.list(owner, null));

        assertThat(items.keySet()).containsExactlyInAnyOrder("approval:" + declined, "approval:" + expired, "approval:" + policy);
        assertState(items.get("approval:" + declined), FinishedKindView.APPROVAL, FinishedStateView.DROPPED);
        assertThat(items.get("approval:" + declined).finishedAt()).isEqualTo(t.plusSeconds(10));
        assertState(items.get("approval:" + expired), FinishedKindView.APPROVAL, FinishedStateView.DROPPED);
        assertState(items.get("approval:" + policy), FinishedKindView.APPROVAL, FinishedStateView.FAILED);
        assertThat(items.get("approval:" + policy).detail().errorCode()).isEqualTo("policy_denied");
        assertThat(items.get("approval:" + policy).finishedAt()).isEqualTo(t.plusSeconds(40));
        assertThat(items.get("approval:" + declined).detail().errorCode()).isNull();
    }


    @Test
    @DisplayName("같은 답의 같은 도구라도 실행한 줄, 그만둔 줄, 실행하지 못한 줄은 따로 묶고 실행하지 못한 줄은 까닭 코드마다 나누며 묶음 열쇠는 가장 먼저 만든 줄의 공개 번호다")
    void approvalGroupsByOutcome() {
        Instant t = FROM.plusSeconds(2 * 86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        UUID firstMade = fixture.action(answer, "gmail", "send_mail", "WRITE", "SUCCEEDED", t.plusSeconds(10), t.plusSeconds(50));
        UUID secondMade = fixture.action(answer, "gmail", "send_mail", "WRITE", "SUCCEEDED", t.plusSeconds(20), t.plusSeconds(30));
        UUID declinedA = fixture.action(answer, "gmail", "send_mail", "WRITE", "REJECTED", t.plusSeconds(60), null);
        fixture.action(answer, "gmail", "send_mail", "WRITE", "REJECTED", t.plusSeconds(70), null);
        UUID refused = fixture.action(answer, "gmail", "send_mail", "WRITE", "REJECTED", t.plusSeconds(80), null);
        fixture.refuse(refused, "not_executable", t.plusSeconds(90));
        UUID refusedAgain = fixture.action(answer, "gmail", "send_mail", "WRITE", "REJECTED", t.plusSeconds(81), null);
        fixture.refuse(refusedAgain, "not_executable", t.plusSeconds(91));
        UUID policy = fixture.action(answer, "gmail", "send_mail", "WRITE", "REJECTED", t.plusSeconds(82), null);
        fixture.refuse(policy, "policy_denied", t.plusSeconds(92));

        Map<String, FinishedItem> items = byKey(service.list(owner, null));

        assertThat(items.keySet()).containsExactlyInAnyOrder("approvals:" + firstMade, "approvals:" + declinedA, "approvals:" + refused,
            "approval:" + policy);
        assertThat(items.get("approvals:" + refused).detail().errorCode()).isEqualTo("not_executable");
        assertThat(items.get("approval:" + policy).detail().errorCode()).isEqualTo("policy_denied");
        assertThat(items.get("approvals:" + firstMade).detail().members()).extracting(member -> member.actionId())
            .containsExactly(secondMade, firstMade);
        assertThat(items.get("approvals:" + firstMade).state()).isEqualTo(FinishedStateView.DONE);
        assertThat(items.get("approvals:" + declinedA).state()).isEqualTo(FinishedStateView.DROPPED);
        assertThat(items.get("approvals:" + refused).state()).isEqualTo(FinishedStateView.FAILED);
    }


    @Test
    @DisplayName("before 를 주면 그 날 앞 7일이다. 12월 1일이면 11월 24일 0시는 들고 12월 1일 0시는 빠지며 to 는 11월 30일이다")
    void beforeRange() {
        Instant first = Instant.parse("2026-11-23T15:00:00Z");
        Instant end = Instant.parse("2026-11-30T15:00:00Z");
        UUID inside = fixture.followUp(owner, null, null, "범위 첫 순간", "DONE", first);
        UUID last = fixture.followUp(owner, null, null, "범위 끝 바로 앞", "DONE", end.minusSeconds(60));
        fixture.followUp(owner, null, null, "범위 끝 순간", "DONE", end);
        fixture.followUp(owner, null, null, "범위 앞", "DONE", first.minusSeconds(60));

        FinishedWorkView view = service.list(owner, LocalDate.parse("2026-12-01"));

        assertThat(view.today()).isEqualTo(LocalDate.parse("2026-12-04"));
        assertThat(view.from()).isEqualTo(LocalDate.parse("2026-11-24"));
        assertThat(view.to()).isEqualTo(LocalDate.parse("2026-11-30"));
        assertThat(view.items()).extracting(FinishedItem::key).containsExactly("follow-up:" + last, "follow-up:" + inside);
    }


    @Test
    @DisplayName("인자가 없으면 to 는 오늘이고, 가장 이른 실행이나 할 일이 범위 첫 순간보다 앞일 때만 earlier 가 참이며, before 가 오늘이면 어제까지이고 오늘 뒤 before 는 VALIDATION_FAILED 다")
    void earlierAndValidation() {
        FinishedWorkView fresh = service.list(owner, null);
        assertThat(fresh.to()).isEqualTo(LocalDate.parse("2026-12-04"));
        assertThat(fresh.earlier()).isFalse();
        assertThat(service.list(owner, LocalDate.parse("2026-12-04")).to()).isEqualTo(LocalDate.parse("2026-12-03"));

        fixture.root(owner, agent, room, FROM.minusSeconds(1), FROM, ExecutionStatus.SUCCEEDED);

        assertThat(service.list(owner, null).earlier()).isTrue();
        assertThatThrownBy(() -> service.list(owner, LocalDate.parse("2026-12-05")))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
    }


    @Test
    @DisplayName("끝난 맡긴 일 안에 확인하지 않은 실행하지 못한 승인이 남으면 줄이 없고, 확인하면 확인 시각에 끝난 줄로 나온다")
    void taskWithPendingRefusal() {
        Instant t = FROM.plusSeconds(3 * 86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        AgentExecution delegated = fixture.delegation(answer, agent, t.plusSeconds(1), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        UUID refused = fixture.action(delegated, "gmail", "send_mail", "WRITE", "REJECTED", t.plusSeconds(50), null);
        fixture.refuse(refused, "connection_changed", null);

        assertThat(service.list(owner, null).items()).isEmpty();

        fixture.refuse(refused, "connection_changed", t.plusSeconds(500));

        assertThat(service.list(owner, null).items()).singleElement().satisfies(item -> {
            assertThat(item.key()).isEqualTo("task:" + delegated.id());
            assertThat(item.finishedAt()).isEqualTo(t.plusSeconds(500));
        });
    }


    @Test
    @DisplayName("그만둔 맡긴 일은 확인하지 않은 실행하지 못한 승인이 남아도 그만둠으로 나온다")
    void stoppedTaskWithPendingRefusal() {
        Instant t = FROM.plusSeconds(3 * 86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        AgentExecution stopped = fixture.delegation(answer, agent, t.plusSeconds(1), t.plusSeconds(100), ExecutionStatus.CANCELLED);
        UUID refused = fixture.action(stopped, "gmail", "send_mail", "WRITE", "REJECTED", t.plusSeconds(50), null);
        fixture.refuse(refused, "not_executable", null);

        assertThat(service.list(owner, null).items()).extracting(FinishedItem::key, FinishedItem::state)
            .containsExactly(tuple("task:" + stopped.id(), FinishedStateView.DROPPED));
    }


    @Test
    @DisplayName("before 범위의 맡긴 일은 끝 순간 전에 끝난 것만 들고 끝 순간에 끝난 맡긴 일은 빠진다")
    void taskRangeEnd() {
        Instant end = Instant.parse("2026-11-30T15:00:00Z");
        AgentExecution answer = fixture.root(owner, agent, room, end.minusSeconds(3600), end.minusSeconds(3595), ExecutionStatus.SUCCEEDED);
        AgentExecution inside = fixture.delegation(answer, agent, end.minusSeconds(3590), end.minusSeconds(1), ExecutionStatus.SUCCEEDED);
        fixture.delegation(answer, agent, end.minusSeconds(3580), end, ExecutionStatus.SUCCEEDED);

        assertThat(service.list(owner, LocalDate.parse("2026-12-01")).items()).extracting(FinishedItem::key)
            .containsExactly("task:" + inside.id());
    }


    @Test
    @DisplayName("끝난 맡긴 일 줄은 결과를 전한 답에 묶인 HTML 결과물과 넣은 파일을 files 로 갖고, 지운 결과물은 지운 표시로 남으며 다른 답의 파일은 없다")
    void taskFilesFromResultAnswer() {
        Instant t = FROM.plusSeconds(86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        ChatMessage result = fixture.answer(room, answer, "결과를 정리했어요.", t.plusSeconds(4));
        AgentExecution done = fixture.delegation(answer, agent, t.plusSeconds(1), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        Long html = fixture.htmlArtifact(room, result, "report/summary.html", t.plusSeconds(4), null);
        Long gone = fixture.htmlArtifact(room, result, "old.html", t.plusSeconds(4), t.plusSeconds(50));
        Long put = fixture.putFile(owner, room, result, "files/가계부.xlsx", t.plusSeconds(4));
        AgentExecution other = fixture.root(owner, agent, room, t.plusSeconds(200), t.plusSeconds(205), ExecutionStatus.SUCCEEDED);
        ChatMessage otherAnswer = fixture.answer(room, other, "다른 답", t.plusSeconds(204));
        fixture.htmlArtifact(room, otherAnswer, "other.html", t.plusSeconds(204), null);

        FinishedItem task = byKey(service.list(owner, null)).get("task:" + done.id());

        assertThat(task.files()).extracting(MessageFile::id, MessageFile::title, MessageFile::type, MessageFile::deleted)
            .containsExactly(tuple(html, "summary.html", MessageFileType.HTML, false), tuple(gone, "old.html", MessageFileType.HTML, true),
                tuple(put, "가계부.xlsx", MessageFileType.FILE, false));
        assertThat(byKey(service.list(owner, null)).values()).filteredOn(item -> item.kind() != FinishedKindView.TASK)
            .allSatisfy(item -> assertThat(item.files()).isEmpty());
    }


    @Test
    @DisplayName("결과 도착 알림 줄로 전한 결과는 그 알림 줄 뒤 같은 대화의 첫 답을 결과 답으로 고른다")
    void firstAnswerAfterNotice() {
        Instant t = FROM.plusSeconds(86400);
        AgentExecution before = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        fixture.answer(room, before, "앞 답", t.plusSeconds(4));
        ChatMessage notice = fixture.notice(room, "맡긴 일의 결과가 왔어요", t.plusSeconds(10));
        AgentExecution after = fixture.root(owner, agent, room, t.plusSeconds(11), t.plusSeconds(20), ExecutionStatus.SUCCEEDED);
        ChatMessage first = fixture.answer(room, after, "결과를 전해요", t.plusSeconds(19));
        AgentExecution later = fixture.root(owner, agent, room, t.plusSeconds(30), t.plusSeconds(40), ExecutionStatus.SUCCEEDED);
        fixture.answer(room, later, "그 뒤 답", t.plusSeconds(39));

        assertThat(answers.firstAnswerIdsAfter(room.id(), List.of(notice.id()))).containsExactly(Map.entry(notice.id(), first.id()));
    }


    /** 그 실행이 답한 질문을 적는다. */
    private void ask(AgentExecution execution, ChatMessage question) {
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", question.id(), execution.id());
    }


    private static Map<String, FinishedItem> byKey(FinishedWorkView view) {
        return view.items().stream().collect(Collectors.toMap(FinishedItem::key, Function.identity()));
    }


    private static void assertState(FinishedItem item, FinishedKindView kind, FinishedStateView state) {
        assertThat(item.kind()).isEqualTo(kind);
        assertThat(item.state()).isEqualTo(state);
    }
}
