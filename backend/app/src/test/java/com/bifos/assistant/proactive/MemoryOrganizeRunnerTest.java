package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.purge.application.ConversationPurger;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.feedback.application.MaintenanceEventLog;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.memory.application.MemoryCaptureLimit;
import com.bifos.assistant.memory.application.MemoryOrganizing;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.infra.MemoryRevisionRepository;
import com.bifos.assistant.memory.MemorySupersedeRows;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.organize.application.MemoryMaintenanceSchedule;
import com.bifos.assistant.proactive.organize.application.MemoryOrganizeRunner;
import com.bifos.assistant.proactive.organize.config.MemoryOrganizeProperties;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.OverridableLiveProperties;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.user.domain.AppUser;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 하루 정리 실행기(docs/features/memory/memory-capture-rules/design.md 의 「하루 정리(PR2)」, 「하루 정리 실행」, 스펙 REQ8)를 대역 Hermes 로 돌린다.
 * 모델의 기억 도구 호출과 도구 경계는 {@code McpMemoryOrganizeWriteTest} 와 {@code ToolGuardEndpointTest} 가 본다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class MemoryOrganizeRunnerTest extends ProactiveTestSupport {

    private static final String NOTICE = "기억을 정리했어요 [정리한 기억 보기](/memory)";

    @Autowired
    MemoryOrganizeRunner runner;

    @Autowired
    MemoryOrganizing organizing;

    @Autowired
    LiveProperties<MemoryOrganizeProperties> properties;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    MemoryService memoryService;

    @Autowired
    MemoryRepository memories;

    @Autowired
    MemoryRevisionRepository revisions;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ConversationPurger purger;

    @Autowired
    MaintenanceEventLog maintenanceEvents;

    @Autowired
    MemoryMaintenanceSchedule maintenanceSchedule;

    private CurrentUser user;


    @BeforeEach
    void prepareOrganize() {
        OverridableLiveProperties.during(properties, new MemoryOrganizeProperties(true));
        when(connector.readToolGuard(anyString())).thenReturn(true);
        user = newUser();
        primaries.make(user, newAgent(user));
        // 다른 테스트 클래스가 같은 사용자 번호로 남긴 줄이 있으면 고정 시계보다 늦은 변경으로 읽혀 정리가 다시 열린다
        cleanOrganize();
    }


    @AfterEach
    void cleanOrganize() {
        jdbc.update("DELETE FROM memory_capture WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", user.id());
        jdbc.update("DELETE FROM memory_revision WHERE owner_user_id = ?", user.id());
        jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", user.id());
    }


    @Test
    @DisplayName("스위치가 꺼져 있으면 정리가 필요한 사용자도 열지 않는다")
    void switchOffDoesNothing() throws Exception {
        OverridableLiveProperties.during(properties, new MemoryOrganizeProperties(false));
        fact("고양이", "고양이 둘을 키운다");

        tick();

        assertThat(organizeChecks()).isEmpty();
    }


    @Test
    @DisplayName("하루 정리 스위치가 꺼져 있으면 정비 작업은 규칙에 걸린 문서도 보관하지 않고, 켜면 보관한다. 꺼진 채 보관하면 알림 줄이 없어서다")
    void maintenanceFollowsOrganizeSwitch() {
        Memory older = fact("겹친 메모", "토요일마다 수영 레슨");
        Memory newer = fact("겹친 메모", "토요일마다 수영 레슨");
        OverridableLiveProperties.during(properties, new MemoryOrganizeProperties(false));

        assertThat(maintenanceSchedule.runFor(List.of(user.id()))).isFalse();
        assertThat(memories.findById(newer.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);

        OverridableLiveProperties.during(properties, new MemoryOrganizeProperties(true));
        assertThat(maintenanceSchedule.runFor(List.of(user.id()))).isTrue();
        assertThat(memories.findById(newer.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.ARCHIVE);
        assertThat(memories.findById(older.id()).orElseThrow().retrieval()).isEqualTo(MemoryRetrieval.SEARCH);
    }


    @Test
    @DisplayName("코드 단계가 비밀값을 [지움] 으로 바꾸고 비밀값만 있던 줄과 거절 줄, 옛 대체 줄을 지우며 짧은 사실은 남긴다. 두 번 돌려도 같다")
    void cleanStep() {
        Memory card = fact("카드 번호", "4111 1111 1111 1111");
        Memory mixed = fact("회사 메일", "아이디 dad, 비밀번호는 abcd1234! 로 바꿨다");
        Memory birthday = fact("엄마 생일", "엄마 생일 3월");
        Memory rejected = memoryService.proposeUser(user, "거절한 제안", "거절한 본문", 1L);
        jdbc.update("UPDATE memory SET status = 'REJECTED' WHERE id = ?", rejected.id());
        Memory old = fact("옛 운동", "수영을 했다");
        Memory fresh = fact("운동", "수영과 요가를 한다");
        MemorySupersedeRows.supersede(jdbc, old.id(), fresh.id());

        int first = organizing.clean(user.id(), "core");
        int second = organizing.clean(user.id(), "core");

        assertThat(first).isEqualTo(4);
        assertThat(second).isZero();
        assertThat(memories.findById(card.id())).isEmpty();
        assertThat(memories.findById(rejected.id())).isEmpty();
        assertThat(memories.findById(old.id())).isEmpty();
        Memory scrubbed = memories.findById(mixed.id()).orElseThrow();
        assertThat(scrubbed.content()).isEqualTo("아이디 dad, 비밀번호는 [지움] 로 바꿨다");
        assertThat(scrubbed.provenance().marks()).extracting(Mark::kind).containsExactly(Kind.CLEANUP);
        assertThat(revisions.findByIdMemoryIdOrderByIdRevisionAsc(mixed.id())).allSatisfy(revision -> assertThat(revision.blanked()).isTrue());
        assertThat(memories.findById(birthday.id()).orElseThrow().content()).isEqualTo("엄마 생일 3월");
        assertThat(memories.findById(fresh.id())).isPresent();
    }


    @Test
    @DisplayName("날짜와 회원번호가 다른 칸에 있어 이어 보면 걸리는 줄은 통째로 지우지 않고 긴 번호만 가린다")
    void keepsRowWhenOnlyDateAndMemberNumberJoin() {
        Memory account = fact("도서관 회원번호 1234567890", "국민은행 123456-78-901234 2026-12-26 10:30 개설");
        Memory visit = fact("회원번호 1234567890", "우체국 2026-12-26 10:30 방문");

        organizing.clean(user.id(), "core");

        assertThat(memories.findById(account.id()).orElseThrow().title()).isEqualTo("도서관 회원번호 [지움]");
        assertThat(memories.findById(account.id()).orElseThrow().content()).contains("개설").doesNotContain("901234");
        assertThat(memories.findById(visit.id()).orElseThrow().title()).isEqualTo("회원번호 [지움]");
        assertThat(memories.findById(visit.id()).orElseThrow().content()).isEqualTo("우체국 2026-12-26 10:30 방문");
        assertThat(organizing.clean(user.id(), "core")).as("다시 돌려도 바뀌지 않는다").isZero();
    }


    @Test
    @DisplayName("제목이 비밀번호이고 본문이 값만인 줄처럼 칸을 이어야 걸리는 비밀값은 칸마다 지울 수 없어 줄째 지운다")
    void cleanStepErasesSecretSplitAcrossFields() {
        Memory split = fact("비밀번호", "abcd1234!");

        assertThat(organizing.clean(user.id(), "core")).isEqualTo(1);

        assertThat(memories.findById(split.id())).isEmpty();
        assertThat(revisions.findByIdMemoryIdOrderByIdRevisionAsc(split.id())).allSatisfy(revision -> assertThat(revision.blanked()).isTrue());
    }


    @Test
    @DisplayName("성공한 정리는 새 점검 자리에서 읽기 경계로 열리고, 성공 뒤에만 남은 제안을 지우며 기본 대화에 알림 줄 하나를 남기고 그날 다시 열지 않는다")
    void organizesOnceAndNotifies() throws Exception {
        fact("고양이", "고양이 둘을 키운다");
        Memory proposal = leftoverProposal("이사 날짜", "이사는 1월 15일");
        answerWith("1개를 정리했다");

        tick();

        ProactiveCheck check = onlyOrganizeCheck();
        assertThat(check.targetCollection()).as("기본 비서가 받는 영역 전부를 보는 전체 실행이다").isNull();
        assertThat(check.organizeCollections()).contains("core", "knowledge").doesNotContain("identity", "task-knowledge");
        assertThat(check.writesAllowed()).isFalse();
        assertThat(check.status()).isEqualTo(CheckStatus.SUCCEEDED);
        HermesRunCommand sent = stub().received().getLast();
        assertThat(sent.instructions()).contains("기억 정리", "replaces", "knowledge_archive");
        assertThat(sent.input()).contains("<external-data>", "번호 " + proposal.id() + ", 영역 core, 종류 새 문서", "이사 날짜")
            .containsPattern("정리할 기억 영역: [^\\n]*\\bcore\\b[^\\n]*\\bknowledge\\b");

        tick();
        tick();

        assertThat(memories.findById(proposal.id())).as("성공한 정리 뒤 남은 제안은 지운다").isEmpty();
        assertThat(roomLines()).containsExactly(NOTICE);
        assertThat(organizeChecks()).hasSize(1);
    }


    @Test
    @DisplayName("풀지 못해 모델에 주지 못한 제안은 성공한 정리 뒤에도 지우지 않고, 쓰는 중인 문서 없이 그 제안만 남았으면 다음 날 정리를 열 까닭이 되지 않는다")
    void keepsUnreadableProposal() throws Exception {
        Memory sealed = fact("고양이", "고양이 둘을 키운다");
        Memory readable = leftoverProposal("이사 날짜", "이사는 1월 15일");
        Memory unreadable = leftoverProposal("깨진 제안", "풀 수 없는 본문");
        jdbc.update("UPDATE memory SET title = 'v1.AAAAAAAAAAAAAAAA.AAAA', data_key_id = (SELECT data_key_id FROM memory WHERE id = ?) WHERE id = ?",
            sealed.id(), unreadable.id());
        answerWith("1개를 정리했다");

        tick();
        tick();

        assertThat(memories.findById(readable.id())).isEmpty();
        assertThat(memories.findById(unreadable.id())).isPresent();
        assertThat(organizeChecks()).extracting(ProactiveCheck::status).containsExactly(CheckStatus.SUCCEEDED);
        assertThat(organizing.hasProposals(user.id(), "core")).as("풀지 못한 제안만 남으면 정리할 제안이 없다").isFalse();
        archive(sealed);
        clock.set(clock.instant().plus(Duration.ofDays(1)));
        tick();
        assertThat(organizeChecks()).hasSize(1);
    }


    @Test
    @DisplayName("정리가 문서를 읽은 뒤 끝나기 전에 바뀐 문서도 다음 날 정리가 다시 본다")
    void reopensForChangeDuringRun() throws Exception {
        Memory fact = fact("고양이", "고양이 둘을 키운다");
        answerWith("바꿀 것이 없다");
        tick();
        ProactiveCheck check = onlyOrganizeCheck();
        jdbc.update("UPDATE proactive_check SET finished_at = ? WHERE id = ?", Timestamp.from(check.startedAt().plusSeconds(10)), check.id());
        jdbc.update("UPDATE memory SET updated_at = ? WHERE id = ?", Timestamp.from(check.startedAt().plusSeconds(5)), fact.id());

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        tick();

        assertThat(organizeChecks()).hasSize(2);
    }


    @Test
    @DisplayName("자정을 넘겨 다음 차례가 와도 어제 성공한 정리의 남은 제안을 지운다")
    void deletesProposalsOfRunFinishedBeforeMidnight() throws Exception {
        fact("고양이", "고양이 둘을 키운다");
        Memory proposal = leftoverProposal("이사 날짜", "이사는 1월 15일");
        answerWith("1개를 정리했다");

        tick();
        assertThat(onlyOrganizeCheck().status()).isEqualTo(CheckStatus.SUCCEEDED);
        assertThat(memories.findById(proposal.id())).as("마무리는 다음 차례가 한다").isPresent();

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        tick();

        assertThat(memories.findById(proposal.id())).isEmpty();
    }


    @Test
    @DisplayName("실패한 정리는 남은 제안을 지우지 않고 그날 세 번까지 다시 연 뒤 멈추며, 다음 날 다시 연다")
    void retriesThreeTimesPerDay() throws Exception {
        fact("고양이", "고양이 둘을 키운다");
        Memory proposal = leftoverProposal("이사 날짜", "이사는 1월 15일");
        stub().willFail(new ApiException(ErrorCode.HERMES_UNAVAILABLE, "down"));

        for (int attempt = 0; attempt < 5; attempt++) {
            tick();
        }

        assertThat(organizeChecks()).hasSize(3).allMatch(check -> check.status() == CheckStatus.FAILED);
        assertThat(memories.findById(proposal.id())).isPresent();
        assertThat(roomLines()).isEmpty();

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        tick();
        assertThat(organizeChecks()).hasSize(4);
    }


    @Test
    @DisplayName("새 기준에 맞아 바뀐 것이 없으면 알림 줄이 없다. 쓰는 중인 문서가 있으면 바뀐 것이 없어도 다음 날 다시 열어 지난 마감을 보고, 쓰는 중인 문서가 없으면 열지 않는다")
    void nothingChangedNoNotice() throws Exception {
        Memory fact = fact("고양이", "고양이 둘을 키운다");
        answerWith("바꿀 것이 없다");

        tick();
        tick();

        assertThat(organizeChecks()).hasSize(1);
        assertThat(roomLines()).isEmpty();
        clock.set(clock.instant().plus(Duration.ofDays(1)));
        tick();
        assertThat(organizeChecks()).as("날짜만 지나도 끝난 일과 지난 마감을 보려고 다시 연다").hasSize(2);

        archive(fact);
        clock.set(clock.instant().plus(Duration.ofDays(1)));
        tick();
        tick();
        assertThat(organizeChecks()).as("쓰는 중인 문서가 없는 collection 은 열지 않는다").hasSize(2);
    }


    @Test
    @DisplayName("정비 작업이 규칙으로 보관만 하고 하루 정리를 열 것이 없는 사용자도 그날 「기억 n개를 보관했어요」 알림 줄 하나를 받는다")
    void ruleArchiveAloneNotifies() throws Exception {
        maintenanceEvents.applied(user.id(), 990_501L, "ARCHIVE", 1, null, clock.instant());
        maintenanceEvents.applied(user.id(), 990_502L, "DEDUP", 1, null, clock.instant());

        tick();
        tick();

        assertThat(organizeChecks()).isEmpty();
        assertThat(roomLines()).containsExactly("기억 2개를 보관했어요 [정리한 기억 보기](/memory)");
    }


    @Test
    @DisplayName("그날 알림 줄은 하루 정리 모델의 보관과 정비 작업의 규칙 보관을 더한 수를 알린다")
    void noticeCountsModelAndRuleArchives() throws Exception {
        fact("고양이", "고양이 둘을 키운다");
        answerWith("1개를 보관했다");
        tick();
        ProactiveCheck check = onlyOrganizeCheck();
        Memory archived = fact("끝난 이사", "이사는 지난달에 끝났다");
        archive(archived);
        captures.save(MemoryCapture.of(archived.id(), user.id(), null, check.rootExecutionId(), MemoryCaptureKind.ARCHIVED, 1, null, false));
        maintenanceEvents.applied(user.id(), 990_503L, "ARCHIVE", 1, null, clock.instant());

        tick();

        assertThat(roomLines()).containsExactly("기억 2개를 보관했어요 [정리한 기억 보기](/memory)");
    }


    @Test
    @DisplayName("하루 상한을 다 쓴 날의 collection 은 바뀐 문서가 없어도 다음 날 다시 골라진다")
    void cappedDayReopensNextDay() throws Exception {
        fact("고양이", "고양이 둘을 키운다");
        answerWith("정리했다");
        tick();
        ProactiveCheck check = onlyOrganizeCheck();
        for (int i = 0; i < MemoryCaptureLimit.ORGANIZE_DAILY_MAX; i++) {
            Memory archived = fact("보관 " + i, "보관 본문 " + i);
            captures.save(MemoryCapture.of(archived.id(), user.id(), null, check.rootExecutionId(), MemoryCaptureKind.ARCHIVED, 1, null, false));
        }
        jdbc.update("UPDATE memory SET updated_at = ? WHERE owner_user_id = ?", Timestamp.from(check.startedAt()), user.id());

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        tick();

        assertThat(organizeChecks()).hasSize(2);
    }


    @Test
    @DisplayName("끝난 정리의 점검 자리를 닫으면 대화 정리가 그 실행의 Hermes session 을 지운다")
    void deletesSessionAfterRun() throws Exception {
        fact("고양이", "고양이 둘을 키운다");
        answerWith("정리했다");

        tick();
        purger.purgeDue(clock.instant().plus(Duration.ofDays(1)));

        ProactiveCheck check = onlyOrganizeCheck();
        assertThat(check.hermesRootSessionId()).isNotNull();
        assertThat(stub().deletedSessions()).extracting(StubHermesRunsClient.SessionLookup::sessionId).contains(check.hermesRootSessionId());
    }


    @Test
    @DisplayName("기본 비서가 받지 않는 identity 영역에 쓰는 중인 기억이 있으면 전체 실행이 끝난 뒤 다음 차례에 identity 하나만 보는 실행을 따로 연다")
    void opensSeparateIdentityRun() throws Exception {
        fact("고양이", "고양이 둘을 키운다");
        Memory identity = fact("말투", "존댓말로 짧게 답한다");
        jdbc.update("UPDATE memory SET collection = 'identity' WHERE id = ?", identity.id());
        answerWith("바꿀 것이 없다");

        tick();
        assertThat(onlyOrganizeCheck().organizesAllAreas()).as("한 차례에 실행 하나만 연다").isTrue();
        tick();

        List<ProactiveCheck> rows = organizeChecks();
        assertThat(rows).hasSize(2);
        assertThat(rows).filteredOn(ProactiveCheck::organizesAllAreas).singleElement()
            .satisfies(all -> assertThat(all.organizeCollections()).contains("core").doesNotContain("identity"));
        assertThat(rows).filteredOn(row -> "identity".equals(row.targetCollection())).singleElement()
            .satisfies(only -> assertThat(only.organizeCollections()).containsExactly("identity"));
        List<HermesRunCommand> sent = stub().received();
        assertThat(sent.get(sent.size() - 2).instructions()).as("전체 실행의 기억 문맥").contains("고양이", "정리에 필요하면 다른 도구도 쓸 수 있다").doesNotContain("존댓말로 짧게");
        assertThat(sent.getLast().instructions()).as("identity 실행의 기억 문맥").contains("말투", "이 실행은 기억 도구만 쓴다").doesNotContain("고양이 둘을", "정리에 필요하면 다른 도구도 쓸 수 있다");
    }


    @Test
    @DisplayName("정리가 시작된 뒤 새로 남은 제안은 그 정리가 성공해도 지우지 않는다")
    void keepsProposalMadeDuringRun() throws Exception {
        fact("고양이", "고양이 둘을 키운다");
        Memory before = leftoverProposal("이사 날짜", "이사는 1월 15일");
        List<Memory> during = new ArrayList<>();
        stub().willAnswer(command -> {
            clock.set(clock.instant().plusSeconds(5));
            during.add(leftoverProposal("면접 날짜", "면접은 12월 10일"));
            return HermesRunResult.of("run-" + UUID.randomUUID(), null, "completed", "1개를 정리했다", "model", "provider", TokenUsage.empty());
        });

        tick();
        tick();

        assertThat(onlyOrganizeCheck().status()).isEqualTo(CheckStatus.SUCCEEDED);
        assertThat(memories.findById(before.id())).as("시작 전 제안은 지운다").isEmpty();
        assertThat(memories.findById(during.getFirst().id())).as("시작 뒤 제안은 남긴다").isPresent();
    }


    @Test
    @DisplayName("풀리지 않는 [[key]] 가 있는 문서는 하루 정리 입력의 깨진 연결에 번호, 제목, 그 key 로 나오고, 풀리는 연결은 나오지 않는다")
    void listsBrokenLinksInInput() throws Exception {
        memoryService.createDocument(user, "core", "ankle-rehab", "발목 재활", "재활 운동을 한다");
        Memory broken = memoryService.createDocument(user, "core", "ankle", "발목 접질림", "재활은 [[ankle-rehab]] 과 [[ankle-plan]] 을 본다");
        answerWith("바꿀 것이 없다");

        tick();

        String input = stub().received().getLast().input();
        assertThat(input).contains("깨진 연결", "번호 " + broken.id() + ", 제목: 발목 접질림", "풀리지 않는 연결: [[ankle-plan]]")
            .doesNotContain("풀리지 않는 연결: [[ankle-rehab]]");
    }


    private void tick() throws InterruptedException {
        runner.runFor(List.of(appUser()));
        awaitIdle();
    }


    private AppUser appUser() {
        return users.findById(user.id()).orElseThrow();
    }


    /** 꺼내는 방식만 보관으로 바꾼다. 쓰는 중인 문서에서 빠진다. */
    private void archive(Memory memory) {
        jdbc.update("UPDATE memory SET retrieval = 'ARCHIVE' WHERE id = ?", memory.id());
    }


    private Memory fact(String title, String content) {
        return memoryService.create(user, MemoryScope.USER, title, content, false);
    }


    /** 이 기능 전에 에이전트가 남긴 새 문서 제안이다. */
    private Memory leftoverProposal(String title, String content) {
        Memory proposal = memoryService.proposeUser(user, title, content, 990_401L);
        captures.save(MemoryCapture.of(proposal.id(), user.id(), null, 990_401L, MemoryCaptureKind.PROPOSED, null, null, false));
        assertThat(proposal.status()).isEqualTo(MemoryStatus.PROPOSED);
        return proposal;
    }


    private void answerWith(String output) {
        stub().willAnswer(command -> HermesRunResult.of("run-" + UUID.randomUUID(), null, "completed", output, "model", "provider", TokenUsage.empty()));
    }


    private List<ProactiveCheck> organizeChecks() {
        return checks.findAll().stream()
            .filter(row -> row.userId().equals(user.id()) && row.trigger() == CheckTrigger.MEMORY_ORGANIZE)
            .toList();
    }


    private ProactiveCheck onlyOrganizeCheck() {
        List<ProactiveCheck> rows = organizeChecks();
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }


    private List<String> roomLines() {
        return rooms.find(user.id()).map(room -> messages.findByConversationIdOrderByIdAsc(room.id()).stream().map(ChatMessage::content).toList())
            .orElse(List.of());
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}
