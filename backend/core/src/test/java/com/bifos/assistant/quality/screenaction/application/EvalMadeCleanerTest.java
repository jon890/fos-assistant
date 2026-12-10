package com.bifos.assistant.quality.screenaction.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.lock.application.BrowserHandovers;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultService;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultEntry;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultItem;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultPage;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.quality.domain.EvalResult.MadeThing;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.workspace.application.WorkspaceService;
import com.bifos.assistant.workspace.domain.WorkspaceEntry;
import com.bifos.assistant.workspace.domain.WorkspaceEntryKind;
import com.bifos.assistant.workspace.domain.WorkspaceListing;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 평가 문항이 대화 밖에 만든 것을 종류마다 되돌리고, 이미 없는 것은 끝난 것으로, 모르는 종류나 다른 거절은 다시 비울 것으로 남기는지 본다. */
class EvalMadeCleanerTest {

    private static final CurrentUser USER = new CurrentUser(7L, "evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);
    private static final String CONVERSATION = "c0ffee00-0000-0000-0000-000000000001";
    private static final String KEY = "eval-site--first";

    private final ArtifactVaultService vault = mock(ArtifactVaultService.class);
    private final ArtifactVaultFinder vaultItems = mock(ArtifactVaultFinder.class);
    private final WorkspaceService workspace = mock(WorkspaceService.class);
    private final TaskKnowledge knowledge = mock(TaskKnowledge.class);
    private final BrowserHumanHold holds = mock(BrowserHumanHold.class);
    private final BrowserHandovers handovers = mock(BrowserHandovers.class);
    private final EvalMadeCleaner cleaner = new EvalMadeCleaner(vault, vaultItems, workspace, knowledge, holds, handovers);


    @BeforeEach
    void setUp() {
        when(vaultItems.page(eq(7L), any())).thenReturn(new ArtifactVaultPage(List.of(), null, 0, 0, false));
        topLevel(new WorkspaceEntry("eval.md", WorkspaceEntryKind.FILE, 3L, Instant.EPOCH, true, true));
        when(knowledge.personalDocumentId(USER, KEY)).thenReturn(Optional.of(11L));
    }


    @Test
    @DisplayName("내 파일 항목, 작업 폴더 파일, 열쇠로 찾은 개인 요령을 종류마다 그 서비스로 지우고 모두 되돌렸다고 답한다")
    void cleansEachKind() {
        boolean all = cleaner.clean(USER, List.of(new MadeThing(EvalMadeCleaner.VAULT_ITEM, "55"), new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, "eval.md"),
            new MadeThing(EvalMadeCleaner.TASK_KNOWLEDGE, KEY)), true);

        assertThat(all).isTrue();
        verify(vault).delete(7L, 55L);
        verify(workspace).delete(USER, "eval.md");
        verify(knowledge).delete(USER, 11L);
    }


    @Test
    @DisplayName("이미 지워져 없다는 거절과 열쇠의 요령이 없음은 끝난 것으로 보아, 다시 비우기가 같은 줄을 여러 번 돌아도 끝난다")
    void alreadyGoneIsDone() {
        doThrow(new ApiException(ErrorCode.ARTIFACT_NOT_FOUND, "gone")).when(vault).delete(7L, 55L);
        doThrow(new ApiException(ErrorCode.WORKSPACE_ENTRY_NOT_FOUND, "gone")).when(workspace).delete(USER, "eval.md");
        when(knowledge.personalDocumentId(USER, KEY)).thenReturn(Optional.empty());

        assertThat(cleaner.clean(USER, List.of(new MadeThing(EvalMadeCleaner.VAULT_ITEM, "55"), new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, "eval.md"),
            new MadeThing(EvalMadeCleaner.TASK_KNOWLEDGE, KEY)), true)).isTrue();
        verify(knowledge, never()).delete(any(), anyLong());
    }


    @Test
    @DisplayName("작업 폴더 이름을 비울 때 그 이름으로 작업 폴더에서 가져온 내 파일도 지워, 가져온 뒤 문항 줄에 적기 전에 멈춘 항목이 남지 않는다")
    void workspacePathSweepsImportedItems() {
        ArtifactVaultItem imported = new ArtifactVaultItem(55L, "eval.md", 3, 1, Instant.EPOCH, "eval.md", null);
        ArtifactVaultItem fromChat = new ArtifactVaultItem(56L, "eval.md", 3, 1, Instant.EPOCH, "eval.md", null);
        ArtifactVaultItem otherName = new ArtifactVaultItem(57L, "eval-2.md", 3, 1, Instant.EPOCH, "eval-2.md", null);
        when(vaultItems.page(eq(7L), any())).thenReturn(new ArtifactVaultPage(List.of(new ArtifactVaultEntry(imported, null, null, true),
            new ArtifactVaultEntry(fromChat, null, null, false), new ArtifactVaultEntry(otherName, null, null, true)), null, 0, 0, false));

        assertThat(cleaner.clean(USER, List.of(new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, "eval.md")), true)).isTrue();

        verify(vault).delete(7L, 55L);
        verify(vault, never()).delete(7L, 56L);
        verify(vault, never()).delete(7L, 57L);
    }


    @Test
    @DisplayName("가져올 이름의 자리에 폴더가 있으면 문항이 만든 것이 아니라 그 안의 것을 지우지 않고 끝난 것으로 본다")
    void keepsDirectoryWithTheName() {
        topLevel(new WorkspaceEntry("eval.md", WorkspaceEntryKind.DIRECTORY, null, Instant.EPOCH, true, true));

        assertThat(cleaner.clean(USER, List.of(new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, "eval.md")), true)).isTrue();

        verify(workspace, never()).delete(any(), any());
    }


    @Test
    @DisplayName("다른 거절로 하나를 되돌리지 못해도 나머지를 계속 되돌리고, 다시 비우도록 거짓을 돌려준다")
    void otherFailureKeepsGoing() {
        doThrow(new ApiException(ErrorCode.WORKSPACE_DELETE_UNAVAILABLE, "off")).when(workspace).delete(USER, "eval.md");

        boolean all = cleaner.clean(USER, List.of(new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, "eval.md"),
            new MadeThing(EvalMadeCleaner.TASK_KNOWLEDGE, KEY)), true);

        assertThat(all).isFalse();
        verify(knowledge).delete(USER, 11L);
    }


    @Test
    @DisplayName("모르는 종류는 되돌리지 못한 것으로 보아, 그 종류를 아는 버전이 다시 비우게 거짓을 돌려준다")
    void unknownKindIsNotDone() {
        assertThat(cleaner.clean(USER, List.of(new MadeThing("later-kind", "1")), true)).isFalse();
    }


    @Test
    @DisplayName("이 문항의 대화에서 쥔 사람 차지와 어디서 쥐었는지 잊은 차지는 돌려주고, 다른 대화에서 쥔 차지는 그대로 둔다")
    void givesBackOnlyThisQuestionsHold() {
        MadeThing hold = new MadeThing(EvalMadeCleaner.BROWSER_HOLD, CONVERSATION);
        when(holds.held(7L)).thenReturn(true);

        when(holds.heldFrom(7L)).thenReturn(Optional.of("another-conversation"));
        assertThat(cleaner.clean(USER, List.of(hold), true)).isTrue();
        verify(handovers, never()).giveBack(any(), any());

        when(holds.heldFrom(7L)).thenReturn(Optional.of(CONVERSATION));
        assertThat(cleaner.clean(USER, List.of(hold), true)).isTrue();
        when(holds.heldFrom(7L)).thenReturn(Optional.empty());
        assertThat(cleaner.clean(USER, List.of(hold), true)).isTrue();
        verify(handovers, times(2)).giveBack(7L, null);
    }


    @Test
    @DisplayName("문항 대화의 넘기기 카드를 놓지 못했으면 사람 차지를 돌려주지 않고 다시 비울 것으로 남기며, 다른 종류는 그대로 되돌린다")
    void keepsHoldWhileCardsRemain() {
        when(holds.held(7L)).thenReturn(true);
        when(holds.heldFrom(7L)).thenReturn(Optional.of(CONVERSATION));

        boolean all = cleaner.clean(USER, List.of(new MadeThing(EvalMadeCleaner.BROWSER_HOLD, CONVERSATION), new MadeThing(EvalMadeCleaner.TASK_KNOWLEDGE, KEY)),
            false);

        assertThat(all).isFalse();
        verify(handovers, never()).giveBack(any(), any());
        verify(knowledge).delete(USER, 11L);
    }


    @Test
    @DisplayName("쥔 사람 차지가 없으면 돌려줄 것이 없어 끝난 것이다")
    void noHoldIsDone() {
        assertThat(cleaner.clean(USER, List.of(new MadeThing(EvalMadeCleaner.BROWSER_HOLD, CONVERSATION)), true)).isTrue();
        verify(handovers, never()).giveBack(any(), any());
    }


    private void topLevel(WorkspaceEntry entry) {
        when(workspace.list(USER, "", null)).thenReturn(new WorkspaceListing("", List.of(entry), false, null));
    }
}
