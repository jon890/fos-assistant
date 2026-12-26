package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentMemoryCollection;
import com.bifos.assistant.agent.infra.AgentMemoryCollectionRepository;
import com.bifos.assistant.chat.artifact.application.ArtifactService;
import com.bifos.assistant.chat.artifact.application.WorkFolderNotice;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.infra.FollowUpRepository;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.instruction.application.InstructionDocuments;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.application.dto.InstructionVersion;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.userprofile.application.dto.SeedBatch;
import com.bifos.assistant.proactive.check.memoryjob.application.ProfileSeedTurns;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.application.dto.WatchContext;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** 살펴보기 종류마다 Hermes 에 보내는 입력 글 전체를 고정하고, 그 종류의 지시가 나갔는지 본다. 모든 값은 합성이다. */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class CheckKindInputTest extends ProactiveTestSupport {

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ProfileSeedTurns profileSeeds;

    @Autowired
    FollowUpRepository followUps;

    @Autowired
    MemoryService memories;

    @Autowired
    AgentMemoryCollectionRepository grants;

    @Autowired
    ArtifactService artifacts;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    InstructionDocuments documents;

    @Autowired
    InstructionSets sets;

    private CurrentUser user;
    private Agent primary;


    @BeforeEach
    void preparePrimary() {
        when(connector.readToolGuard(anyString())).thenReturn(true);
        user = newUser();
        primary = primaries.make(user, newAgent(user));
        ((StubHermesRunsClient)hermes).willAnswer(command -> answer("[SILENT]"));
        followUps.save(FollowUp.opened(user.id(), 1L, "세탁소 들르기", "laundry", null, false, BASE));
        memories.proposeUser(user, "이사 날짜", "이사는 1월 15일", 990_401L);
    }


    @AfterEach
    void cleanMemory() {
        jdbc.update("DELETE FROM agent_memory_collection WHERE agent_id = ?", primary.id());
        jdbc.update("DELETE FROM notification WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM follow_up WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM memory_revision WHERE owner_user_id = ?", user.id());
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", user.id());
    }


    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        manual         | true  | 이번 실행은 사용자의 질문 없이 Control Plane 이 연 먼저 살펴보기다.
        scheduled      | true  | 이번 실행은 사용자의 질문 없이 Control Plane 이 연 먼저 살펴보기다.
        event          | true  | 이번 실행은 새 사건 살펴보기다.
        briefing       | true  | 이번 실행은 사용자의 질문 없이 Control Plane 이 연 아침 브리핑이다.
        knowledge-seed | true  | Control Plane 이 한 번 연 개인 지식 처음 채우기다.
        organize-all   | false | 정리에 필요하면 다른 도구도 쓸 수 있다.
        organize-one   | false | 전용 기억의 유출을 막으려고 이 실행은 기억 도구만 쓴다.
        profile-seed   | false | Control Plane 이 연 사용자 프로필 처음 나누기다.
        task-suggest   | false | Control Plane 이 하루 한 번 연 맡길 일 제안 고르기다.
        watch          | false | Control Plane 이 정한 간격으로 다시 확인하는 지켜보기다.
        """)
    @DisplayName("살펴보기 종류마다 공통 앞 단락 바로 뒤에 정해 둔 입력 글만 글자 그대로 싣고 그 종류의 지시를 준다")
    void sendsInputOfItsKind(String kind, boolean workFolder, String rule) throws Exception {
        open(kind);
        awaitIdle();

        HermesRunCommand sent = ((StubHermesRunsClient)hermes).received().getLast();
        assertThat(sent.input().replaceAll("번호 \\d+, 영역", "번호 <제안>, 영역")).isEqualTo(preamble(workFolder) + expected(kind));
        assertThat(sent.instructions()).contains(rule);
    }


    @Test
    @DisplayName("저장한 지시문은 다음에 여는 실행이 받고, 그 실행의 공통 지침과 종류의 지시가 같은 판 하나로 기록된다")
    void nextCheckUsesSavedEditionForWholeRun() throws Exception {
        InstructionVersion before = documents.versions(InstructionCatalog.WATCH).getFirst();
        documents.save(InstructionCatalog.WATCH, before.body() + "\n\n덧붙인 시험 문장이다.", before.revision(), user.id());

        open("watch");
        awaitIdle();

        assertThat(((StubHermesRunsClient)hermes).received().getLast().instructions()).contains("덧붙인 시험 문장이다.");
        assertThat(jdbc.queryForList("SELECT s.source_ref FROM execution_context_source s JOIN proactive_check c ON c.root_execution_id = s.execution_id "
            + "WHERE s.source = 'INSTRUCTION_SET' AND c.user_id = ?", String.class, user.id())).containsExactly(sets.current().sourceRef());
    }


    @ParameterizedTest
    @ValueSource(strings = {"manual", "scheduled", "event"})
    @DisplayName("한국 시간 아침 8시에 연 살펴보기는 지금 시각과 지난 살펴보기, 바뀐 기억, 알린 날을 모두 한국의 오늘로 적는다")
    void writesKoreanTimesInTheMorning(String kind) throws Exception {
        grants.save(AgentMemoryCollection.of(primary.id(), "core"));
        clock.set(Instant.parse("2026-11-02T22:30:00Z"));
        startManual(user, primary, candidateOutput());
        jdbc.update("UPDATE proactive_check SET report_opened_at = finished_at WHERE user_id = ?", user.id());
        clock.set(Instant.parse("2026-11-02T22:40:00Z"));
        memories.create(user, MemoryScope.USER, "주말 계획", "산책", "core", MemoryRetrieval.SEARCH);

        clock.set(Instant.parse("2026-11-02T23:00:00Z"));
        open(kind);
        awaitIdle();

        assertThat(((StubHermesRunsClient)hermes).received()).hasSize(2);
        String input = ((StubHermesRunsClient)hermes).received().getLast().input();
        assertThat(input)
            .contains("\n\n지금 시각: 2026-11-03T08:00 (Asia/Seoul, 화요일)\n")
            .contains("- 지난 살펴보기: 2026-11-03T07:30 (Asia/Seoul, 화요일)\n")
            .contains("주말 계획 · 바뀜 2026-11-03\n")
            .contains("예시 회사 지원 마감 하루 전 · https://example.com/position/example-deadline · 알린 날 2026-11-03 · ")
            .contains("- 받아들인 문제 키 · " + CANDIDATE_KEY + " · 알린 날 2026-11-03")
            .doesNotContain("2026-11-02")
            .doesNotContainPattern("\\d{2}:\\d{2}(:\\d{2}(\\.\\d+)?)?Z");
    }


    /** 대화 식별자처럼 실행마다 바뀌는 값이 든 공통 앞 단락이다. 대화 쪽이 만드는 글을 그대로 받아, 그 뒤에 다른 문단이 끼면 견주기가 실패한다. */
    private String preamble(boolean workFolder) {
        Long conversationId = jdbc.queryForObject("SELECT conversation_id FROM proactive_check WHERE user_id = ?", Long.class, user.id());
        String folder = artifacts.agentPreamble(conversations.findById(conversationId).orElseThrow(), false);
        return workFolder ? folder + WorkFolderNotice.UNREADABLE : folder;
    }


    private void open(String kind) {
        Consumer<ProactiveCheck> nothing = check -> {
        };
        String code = primary.code();
        switch (kind) {
            case "manual" -> checkService.start(user, code, CheckTrigger.MANUAL);
            case "scheduled" -> checkService.startScheduled(user, code, false, nothing);
            case "event" -> checkService.startEvent(user, code, event(), nothing);
            case "briefing" -> checkService.startBriefing(user, code, List.of(new BriefingContext.Delegate(990_001L, "helper-a")), briefing(), false, nothing);
            case "knowledge-seed" -> checkService.startMemoryJob(user, code, CheckTrigger.KNOWLEDGE_SEED, nothing);
            case "organize-all" -> checkService.startMemoryOrganize(user, code, null, Set.of("core", "knowledge"), nothing);
            case "organize-one" -> checkService.startMemoryOrganize(user, code, "identity", Set.of("identity"), nothing);
            case "profile-seed" -> checkService.startMemoryJob(user, code, CheckTrigger.PROFILE_SEED, check -> profileSeeds.prepare(check.id(), seed()));
            case "task-suggest" -> checkService.startTaskSuggest(user, code, List.of(), suggest(), false);
            case "watch" -> checkService.startWatch(user, code, watch(), false, nothing);
            default -> throw new IllegalArgumentException(kind);
        }
    }


    private String expected(String kind) throws IOException {
        try (InputStream file = getClass().getResourceAsStream("/proactive/check-kind-input/" + kind + ".txt")) {
            return new String(file.readAllBytes(), StandardCharsets.UTF_8).stripTrailing();
        }
    }


    private static EventBatch event() {
        return new EventBatch(1L, "event-notes", "메모", "메모", "https://notes.example.test/n/{id}", 3, List.of("n1", "n2"));
    }


    private SeedBatch seed() {
        return new SeedBatch(user.id(), false,
            List.of(new SeedBatch.Entry(12L, 3, "음식 취향", "", "앞으로 지수라고 불러 줘.", List.of("name", "tone"))), null, null);
    }


    private static BriefingContext briefing() {
        return new BriefingContext(
            List.of(new BriefingContext.PluginLines("메모", List.of(), List.of(new BriefingContext.Line("새 메모 2건", false), new BriefingContext.Line("지난 메모", true)))),
            List.of(new BriefingContext.Guide("메모", List.of("helper-a"), "새 메모만 읽는다")),
            List.of("일정"),
            List.of(new BriefingContext.Stop("r1", "장보기 주문", "장보기 사이트 로그인", BASE.minus(Duration.ofHours(18)), true, List.of("ask:1"), "ask:1", 1L, "answer:7")))
                .withUserGuides("짧게 세 줄로", List.of(new BriefingContext.UserGuide("메모", "업무 메모만")))
                .withWeb(List.of(new BriefingContext.Web("w1", "달력", "https://calendar.example.test", "example.test", "오늘 일정")), List.of(), null);
    }


    private static SuggestContext suggest() {
        SuggestContext.Facts<String> none = SuggestContext.Facts.none();
        return new SuggestContext(BASE, new SuggestContext.Entrusted(SuggestContext.Facts.of(List.of("숙소 찾기")), none, none, SuggestContext.Facts.unread()),
            SuggestContext.Facts.of(List.of("세탁기 비교 (2026-11-01)")), List.of(new SuggestContext.PastCard("서류 정리해 드릴게요", "mail:m-1", "SEEN", null, false)), true,
            List.of(new SuggestContext.Category("life", "생활과 서류")),
            SuggestContext.Facts.of(List.of(new SuggestContext.Ask(41L, BASE.minus(Duration.ofDays(1)), "할 일 정리해 줘"))),
            new SuggestContext.Repeats(true, List.of(new SuggestContext.RepeatTask("날씨 알림", "0 8 * * *", false)), List.of()), List.of("메모"));
    }


    private static WatchContext watch() {
        return new WatchContext("표 지켜보기", "가상극장의 토요일 저녁 표를 본다", new WatchContext.Past(BASE.minus(Duration.ofHours(1)), "아직 열리지 않았다"), null,
            List.of(new WatchContext.Blocked("다른 표", null)));
    }
}
