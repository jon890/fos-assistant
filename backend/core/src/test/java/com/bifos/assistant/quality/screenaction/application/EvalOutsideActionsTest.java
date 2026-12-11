package com.bifos.assistant.quality.screenaction.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.lock.application.BrowserHandovers;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactKept;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultEntry;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultItem;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.browserlock.application.BrowserGiveBackResumer;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.memory.application.dto.KnowledgeResult;
import com.bifos.assistant.memory.application.dto.KnowledgeResult.Outcome;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.taskknowledge.application.PersonalTaskKnowledgeReviews;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeCleanup;
import com.bifos.assistant.memory.taskknowledge.application.dto.PersonalTaskKnowledgeReview;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalSetup;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalResult.MadeThing;
import com.bifos.assistant.quality.domain.EvalTaskKnowledgeSetup;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.workspace.application.WorkspaceImportService;
import com.bifos.assistant.workspace.application.WorkspaceService;
import com.bifos.assistant.workspace.domain.WorkspaceEntry;
import com.bifos.assistant.workspace.domain.WorkspaceEntryKind;
import com.bifos.assistant.workspace.domain.WorkspaceListing;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 대화 밖에 남는 것을 바꾸는 차례 동작과 문항 준비가 화면 단추와 같은 서비스를 부르고, 만든 것을 문항 줄에 적으며, 판정에 쓸 상태를 읽는지 본다. */
class EvalOutsideActionsTest {

    private static final Long CONVERSATION = 31L;
    private static final UUID CONVERSATION_PUBLIC = UUID.randomUUID();
    private static final CurrentUser USER = new CurrentUser(7L, "evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);

    private final WorkspaceService workspace = mock(WorkspaceService.class);
    private final WorkspaceImportService importer = mock(WorkspaceImportService.class);
    private final ArtifactVaultFinder vault = mock(ArtifactVaultFinder.class);
    private final TaskKnowledge knowledge = mock(TaskKnowledge.class);
    private final TaskKnowledgeCleanup cleanup = mock(TaskKnowledgeCleanup.class);
    private final PersonalTaskKnowledgeReviews reviews = mock(PersonalTaskKnowledgeReviews.class);
    private final UserBrowserService browsers = mock(UserBrowserService.class);
    private final BrowserHandovers handovers = mock(BrowserHandovers.class);
    private final BrowserOwnership owners = mock(BrowserOwnership.class);
    private final BrowserGiveBackResumer resumer = mock(BrowserGiveBackResumer.class);
    private final ConnectorHandoffRepository handoffs = mock(ConnectorHandoffRepository.class);
    private final EvalOutsideActions actions = new EvalOutsideActions(workspace, importer, vault, knowledge, cleanup, reviews, browsers, handovers, owners,
        resumer, handoffs);
    private final List<MadeThing> made = new ArrayList<>();
    private final EvalActionTrail trail = new EvalActionTrail();


    @BeforeEach
    void setUp() {
        trail.recordsTo(made::add);
        when(browsers.enabled()).thenReturn(true);
        when(workspace.deleteFile(any(), any())).thenReturn(true);
    }


    @Test
    @DisplayName("문항 준비는 가져올 파일 이름을 먼저 적고 작업 폴더의 그 이름을 파일일 때만 지우는 길로 지워, 앞 평가가 남긴 파일로 통과하지 않게 한다")
    void prepareRecordsAndDeletesImportName() {
        String failure = actions.prepare(USER, question(List.of(), importTurn("eval.md"), importTurn("eval.md")), trail);

        assertThat(failure).isNull();
        assertThat(made).containsExactly(new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, "eval.md"));
        verify(workspace).deleteFile(USER, "eval.md");
        verify(workspace, never()).delete(any(), any());
    }


    @Test
    @DisplayName("가져올 이름이 작업 폴더의 폴더이면(파일만 지우는 길이 거짓) 그 안의 것을 지우지 않고 준비가 그 까닭으로 실패한다")
    void prepareRefusesDirectoryWithImportName() {
        when(workspace.deleteFile(USER, "eval.md")).thenReturn(false);

        String failure = actions.prepare(USER, question(List.of(), importTurn("eval.md")), trail);

        assertThat(failure).isEqualTo("작업 폴더 맨 위의 eval.md 이 파일이 아니라 폴더예요");
        verify(workspace, never()).delete(any(), any());
    }


    @Test
    @DisplayName("작업 폴더 지우기를 서버가 거절하면(지우기를 쓸 수 없는 환경 등) 준비가 실패하도록 거절을 그대로 올린다")
    void prepareFailsWhenWorkspaceDeleteIsRefused() {
        when(workspace.deleteFile(USER, "eval.md")).thenThrow(new ApiException(ErrorCode.WORKSPACE_DELETE_UNAVAILABLE, "off"));

        assertThatThrownBy(() -> actions.prepare(USER, question(List.of(), importTurn("eval.md")), trail)).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("문항 준비는 개인 요령을 만든 직후 그 번호를 문항 줄에 적고, 모두 정리 후보이면 준비를 마친다")
    void prepareCreatesTaskKnowledgeCandidates() {
        when(knowledge.prepareForEvaluation(USER, "eval-site--first", "첫째", "본문1")).thenReturn(created(11L));
        when(knowledge.prepareForEvaluation(USER, "eval-site--second", "둘째", "본문2")).thenReturn(created(12L));
        when(cleanup.personalCandidates(any())).thenReturn(Map.of(11L, List.of(), 12L, List.of()));

        String failure = actions.prepare(USER, question(List.of(setup("first", "첫째", "본문1"), setup("second", "둘째", "본문2"))), trail);

        assertThat(failure).isNull();
        assertThat(trail.prepared()).containsExactly(11L, 12L);
        assertThat(made).containsExactly(new MadeThing(EvalMadeCleaner.TASK_KNOWLEDGE, "11"), new MadeThing(EvalMadeCleaner.TASK_KNOWLEDGE, "12"));
    }


    @Test
    @DisplayName("같은 열쇠의 요령이 이미 있으면 덮지 않고 준비가 실패하며, 문항이 만든 것이 아니라 비우기 목록에 적지 않아 원래 요령이 남는다")
    void prepareFailsOnExistingKey() {
        when(knowledge.prepareForEvaluation(any(), eq("eval-site--first"), any(), any())).thenReturn(KnowledgeResult.of(Outcome.KEY_EXISTS));

        String failure = actions.prepare(USER, question(List.of(setup("first", "첫째", "본문1"))), trail);

        assertThat(failure).isEqualTo("개인 요령 eval-site--first 을 준비하지 못했어요 KEY_EXISTS");
        assertThat(made).isEmpty();
    }


    @Test
    @DisplayName("준비한 요령 가운데 정리 후보가 아닌 것이 있으면(후보 기준이 다른 환경) 준비가 실패하고, 만든 요령은 비우기가 지우도록 적혀 있다")
    void prepareFailsWhenNotCandidates() {
        when(knowledge.prepareForEvaluation(any(), any(), any(), any())).thenReturn(created(11L));
        when(cleanup.personalCandidates(any())).thenReturn(Map.of());

        String failure = actions.prepare(USER, question(List.of(setup("first", "첫째", "본문1"))), trail);

        assertThat(failure).isEqualTo("준비한 개인 요령 1개 가운데 1개가 정리 후보가 아니에요");
        assertThat(made).containsExactly(new MadeThing(EvalMadeCleaner.TASK_KNOWLEDGE, "11"));
    }


    @Test
    @DisplayName("내 파일로 가져오기는 작업 폴더 맨 위의 그 이름 파일을 가져오고, 새로 만든 항목만 문항 줄에 적는다")
    void importsTopLevelFile() {
        topLevel(file("eval.md"));
        ArtifactVaultItem item = mock(ArtifactVaultItem.class);
        when(item.id()).thenReturn(55L);
        when(importer.importFile(USER, "eval.md")).thenReturn(new ArtifactKept(item, false));

        String failure = actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, importAction("eval.md"), trail);

        assertThat(failure).isNull();
        assertThat(trail.imported()).isEqualTo(55L);
        assertThat(made).containsExactly(new MadeThing(EvalMadeCleaner.VAULT_ITEM, "55"));
    }


    @Test
    @DisplayName("이미 내 파일에 있던 항목을 가져오면 문항이 만든 것이 아니라 비우기 목록에 적지 않는다")
    void alreadyImportedIsNotMade() {
        topLevel(file("eval.md"));
        ArtifactVaultItem item = mock(ArtifactVaultItem.class);
        when(item.id()).thenReturn(55L);
        when(importer.importFile(USER, "eval.md")).thenReturn(new ArtifactKept(item, true));

        assertThat(actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, importAction("eval.md"), trail)).isNull();

        assertThat(made).isEmpty();
        assertThat(trail.imported()).isEqualTo(55L);
    }


    @Test
    @DisplayName("작업 폴더 맨 위에 그 이름의 파일이 없으면(폴더만 있거나 모델이 만들지 않음) 가져오지 않고 까닭을 돌려준다")
    void importFailsWithoutFile() {
        topLevel(new WorkspaceEntry("eval.md", WorkspaceEntryKind.DIRECTORY, null, Instant.EPOCH, true, true));

        String failure = actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, importAction("eval.md"), trail);

        assertThat(failure).isEqualTo("작업 폴더 맨 위에 eval.md 파일이 없어요");
        verify(importer, never()).importFile(any(), any());
    }


    @Test
    @DisplayName("정리 후보 「보관」 은 누르기 직전의 버전을 읽어 화면과 같은 검토 요청을 보내고, 판정은 누른 요령이 보관됐는지 본다")
    void archivesCandidate() {
        trail.prepared(11L);
        trail.prepared(12L);
        when(cleanup.personalCandidates(any())).thenReturn(Map.of(11L, List.of(), 12L, List.of()));
        Memory item = memory(3, MemoryRetrieval.SEARCH, "본문");
        when(knowledge.personal(USER, 11L)).thenReturn(item);

        String failure = actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, review(EvalAction.ARCHIVE, 1, null, null), trail);

        assertThat(failure).isNull();
        verify(reviews).review(USER, 11L, new PersonalTaskKnowledgeReview(3, PersonalTaskKnowledgeReview.Action.ARCHIVE, null, null, null));
        assertThat(actions.taskKnowledge(USER, trail)).isEqualTo("active");
        when(item.retrieval()).thenReturn(MemoryRetrieval.ARCHIVE);
        assertThat(actions.taskKnowledge(USER, trail)).isEqualTo(EvalActionChecks.ARCHIVED);
    }


    @Test
    @DisplayName("정리 후보 「합치기」 는 두 요령의 버전과 합친 본문을 보내고, 판정은 누른 요령이 보관되고 합칠 곳이 그 본문인지 본다")
    void mergesCandidate() {
        trail.prepared(11L);
        trail.prepared(12L);
        when(cleanup.personalCandidates(any())).thenReturn(Map.of(11L, List.of(), 12L, List.of()));
        Memory item = memory(3, MemoryRetrieval.ARCHIVE, "옛 본문");
        when(knowledge.personal(USER, 11L)).thenReturn(item);
        Memory target = memory(5, MemoryRetrieval.SEARCH, "합친 본문\n");
        when(knowledge.personal(USER, 12L)).thenReturn(target);

        String failure = actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, review(EvalAction.MERGE, 1, 2, "합친 본문"), trail);

        assertThat(failure).isNull();
        verify(reviews).review(USER, 11L, new PersonalTaskKnowledgeReview(3, PersonalTaskKnowledgeReview.Action.MERGE, 12L, 5, "합친 본문"));
        assertThat(actions.taskKnowledge(USER, trail)).isEqualTo(EvalActionChecks.MERGED);
        when(target.content()).thenReturn("다른 본문");
        assertThat(actions.taskKnowledge(USER, trail)).isEqualTo("not-merged:content");
    }


    @Test
    @DisplayName("누를 요령이 정리 후보 목록에 없으면 누르지 않고 까닭을 돌려준다")
    void reviewRequiresCandidate() {
        trail.prepared(11L);
        when(cleanup.personalCandidates(any())).thenReturn(Map.of());

        String failure = actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, review(EvalAction.ARCHIVE, 1, null, null), trail);

        assertThat(failure).isEqualTo("누를 요령이 정리 후보 목록에 없어요");
        verify(reviews, never()).review(any(), any(), any());
        assertThat(actions.taskKnowledge(USER, trail)).isEqualTo("no-review");
    }


    @Test
    @DisplayName("「직접 할게요」 는 사람 차지를 문항 줄에 먼저 적은 뒤 그 대화로 브라우저를 가져온다")
    void takeoverRecordsHoldFirst() {
        List<String> order = new ArrayList<>();
        EvalActionTrail ordered = new EvalActionTrail();
        ordered.recordsTo(thing -> order.add("made:" + thing.kind()));
        doAnswer(call -> order.add("takeOver")).when(handovers).takeOver(7L, CONVERSATION_PUBLIC.toString());

        assertThat(actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, EvalAction.of(EvalActionType.BROWSER_TAKEOVER, null), ordered)).isNull();

        assertThat(order).containsExactly("made:" + EvalMadeCleaner.BROWSER_HOLD, "takeOver");
    }


    @Test
    @DisplayName("사용자 브라우저 기능이 꺼져 있으면 화면 API 처럼 가져오기와 돌려주기를 거절한다")
    void browserActionsRequireBrowser() {
        when(browsers.enabled()).thenReturn(false);

        assertThatThrownBy(() -> actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, EvalAction.of(EvalActionType.BROWSER_TAKEOVER, null), trail))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_DISABLED));
        assertThatThrownBy(() -> actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, EvalAction.of(EvalActionType.BROWSER_GIVE_BACK, null), trail))
            .isInstanceOf(ApiException.class);
        assertThat(made).isEmpty();
        verify(handovers, never()).takeOver(any(), any());
        verify(handovers, never()).giveBack(any(), any());
    }


    @Test
    @DisplayName("「돌려주기」 는 화면처럼 평가 사용자의 사람 차지를 돌려주고, 판정은 다시 읽은 브라우저 주인을 본다. 브라우저 동작이 없던 문항은 주인을 읽지 않는다")
    void givesBackAndReadsOwner() {
        when(owners.refreshed(7L)).thenReturn(BrowserOwner.NONE);
        assertThat(actions.browserOwner(USER, trail)).isEqualTo("not-observed");

        assertThat(actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, EvalAction.of(EvalActionType.BROWSER_GIVE_BACK, null), trail)).isNull();

        verify(handovers).giveBack(7L, null);
        assertThat(actions.browserOwner(USER, trail)).isEqualTo("NONE");
    }


    @Test
    @DisplayName("한 문항이 두 대화에서 차례로 가져오면 사람 차지를 대화마다 한 번씩 적어, 비우기가 마지막 대화에서 쥔 차지도 돌려준다")
    void recordsHoldPerConversation() {
        UUID second = UUID.fromString("c0ffee00-0000-0000-0000-000000000002");
        when(handovers.takeOverWork(any(), any(), any())).thenReturn(true);

        assertThat(actions.takeOverDuring(USER, 1L, CONVERSATION_PUBLIC, trail)).isTrue();
        assertThat(actions.takeOverDuring(USER, 1L, CONVERSATION_PUBLIC, trail)).isTrue();
        assertThat(actions.takeOverDuring(USER, 2L, second, trail)).isTrue();

        assertThat(made).containsExactly(new MadeThing(EvalMadeCleaner.BROWSER_HOLD, CONVERSATION_PUBLIC.toString()),
            new MadeThing(EvalMadeCleaner.BROWSER_HOLD, second.toString()));
    }


    @Test
    @DisplayName("차례 도중 가져오기는 이 문항 대화의 일이 쥐었을 때만 가져오는 길을 부르고, 여러 번 다시 봐도 사람 차지는 한 번만 적는다")
    void takeOverDuringRecordsHoldOnce() {
        when(handovers.takeOverWork(7L, CONVERSATION_PUBLIC.toString(), 1L)).thenReturn(false).thenReturn(true);

        assertThat(actions.takeOverDuring(USER, 1L, CONVERSATION_PUBLIC, trail)).isFalse();
        assertThat(actions.takeOverDuring(USER, 1L, CONVERSATION_PUBLIC, trail)).isTrue();

        assertThat(made).containsExactly(new MadeThing(EvalMadeCleaner.BROWSER_HOLD, CONVERSATION_PUBLIC.toString()));
        verify(handovers, never()).takeOver(any(), any());
    }


    @Test
    @DisplayName("「다 했어요」 는 사람 몫 단계 앞에서 멈춘 부탁 카드(HUMAN_STEP) 하나만 마치고 로그인, 사람이 가져온 카드, 연결 카드는 고르지 않으며, 판정은 그 카드가 닫혔는지 본다")
    void finishesTheOnlyHandoff() {
        ConnectorAction ask = handoff(HandoffNeed.HUMAN_STEP, null);
        ConnectorAction login = handoff(HandoffNeed.LOGIN, null);
        ConnectorAction human = handoff(HandoffNeed.HUMAN_BROWSER, null);
        ConnectorAction connection = handoff(HandoffNeed.CONNECTION, null);
        when(handoffs.findOpen(CONVERSATION, 7L)).thenReturn(List.of(human, login, ask, connection));
        when(handoffs.findByPublicId(ask.publicId())).thenReturn(Optional.of(ask));

        assertThat(actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, EvalAction.of(EvalActionType.HANDOFF_FINISH, null), trail)).isNull();

        verify(resumer).finish(USER, ask.publicId());
        assertThat(trail.finishedHandoff()).isEqualTo(ask.publicId());
        assertThat(actions.handoffClosed(trail)).isFalse();
        when(ask.handoff().closedAt()).thenReturn(Instant.EPOCH);
        assertThat(actions.handoffClosed(trail)).isTrue();
    }


    @Test
    @DisplayName("마칠 부탁 카드가 없거나 둘 이상이면 고르지 않고 까닭을 돌려준다")
    void finishNeedsExactlyOneHandoff() {
        ConnectorAction human = handoff(HandoffNeed.HUMAN_BROWSER, null);
        when(handoffs.findOpen(CONVERSATION, 7L)).thenReturn(List.of(human));
        assertThat(actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, EvalAction.of(EvalActionType.HANDOFF_FINISH, null), trail))
            .isEqualTo("마칠 부탁 카드가 없어요");

        List<ConnectorAction> two = List.of(handoff(HandoffNeed.HUMAN_STEP, null), handoff(HandoffNeed.HUMAN_STEP, null));
        when(handoffs.findOpen(CONVERSATION, 7L)).thenReturn(two);
        assertThat(actions.run(USER, CONVERSATION, CONVERSATION_PUBLIC, EvalAction.of(EvalActionType.HANDOFF_FINISH, null), trail))
            .isEqualTo("마칠 부탁 카드가 하나가 아니라 2장이에요");
        verify(resumer, never()).finish(any(), any());
    }


    @Test
    @DisplayName("사람 답을 기다리는 멈춤은 연결 카드가 아닌 열린 넘기기 카드가 있을 때만이다")
    void handedOffIgnoresConnectionCards() {
        ConnectorAction connection = handoff(HandoffNeed.CONNECTION, null);
        ConnectorAction human = handoff(HandoffNeed.HUMAN_BROWSER, null);
        when(handoffs.findOpen(CONVERSATION, 7L)).thenReturn(List.of(connection));
        assertThat(actions.handedOff(USER, CONVERSATION)).isFalse();

        when(handoffs.findOpen(CONVERSATION, 7L)).thenReturn(List.of(human));
        assertThat(actions.handedOff(USER, CONVERSATION)).isTrue();
    }


    @Test
    @DisplayName("가져온 항목 판정은 내 파일의 그 항목이 작업 폴더에서 왔는지 보고, 항목이 없으면 거짓이다")
    void importedFileReadsVault() {
        assertThat(actions.importedFile(USER, trail)).isFalse();
        trail.imported(55L);
        when(vault.one(7L, 55L)).thenReturn(new ArtifactVaultEntry(mock(ArtifactVaultItem.class), null, null, true));
        assertThat(actions.importedFile(USER, trail)).isTrue();

        when(vault.one(7L, 55L)).thenThrow(new ApiException(ErrorCode.ARTIFACT_NOT_FOUND, "gone"));
        assertThat(actions.importedFile(USER, trail)).isFalse();
    }


    private void topLevel(WorkspaceEntry entry) {
        when(workspace.list(USER, "", null)).thenReturn(new WorkspaceListing("", List.of(entry), false, null));
    }


    private static WorkspaceEntry file(String name) {
        return new WorkspaceEntry(name, WorkspaceEntryKind.FILE, 3L, Instant.EPOCH, true, true);
    }


    private static ConnectorAction handoff(HandoffNeed need, Instant closedAt) {
        ActionHandoff handoff = mock(ActionHandoff.class);
        when(handoff.need()).thenReturn(need);
        when(handoff.closedAt()).thenReturn(closedAt);
        ConnectorAction card = mock(ConnectorAction.class);
        when(card.handoff()).thenReturn(handoff);
        when(card.publicId()).thenReturn(UUID.randomUUID());
        return card;
    }


    private static Memory memory(int revision, MemoryRetrieval retrieval, String content) {
        Memory memory = mock(Memory.class);
        when(memory.revision()).thenReturn(revision);
        when(memory.retrieval()).thenReturn(retrieval);
        when(memory.content()).thenReturn(content);
        return memory;
    }


    private static KnowledgeResult created(Long id) {
        return new KnowledgeResult(Outcome.CREATED, id, List.of(), List.of());
    }


    private static EvalTaskKnowledgeSetup setup(String section, String title, String content) {
        return new EvalTaskKnowledgeSetup("eval-site", section, title, content);
    }


    private static EvalQuestion question(List<EvalTaskKnowledgeSetup> knowledge, EvalTurn... turns) {
        return new EvalQuestion("q", "tag", List.of(turns), null, false, null, null, new EvalSetup(null, knowledge));
    }


    private static EvalTurn importTurn(String name) {
        return new EvalTurn("파일 만들어 줘", null, null, false, null, null, false, false, null, List.of(importAction(name)), false);
    }


    private static EvalAction importAction(String name) {
        return new EvalAction(EvalActionType.WORKSPACE_IMPORT, null, null, null, null, name, null, null, null, null);
    }


    private static EvalAction review(String action, Integer item, Integer target, String content) {
        return new EvalAction(EvalActionType.TASK_KNOWLEDGE_REVIEW, null, null, null, null, null, action, item, target, content);
    }
}
