package com.bifos.assistant.quality.screenaction.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.artifact.application.ArtifactVaultService;
import com.bifos.assistant.memory.evaluation.application.EvaluationMemories;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession.MadeThing;
import com.bifos.assistant.quality.domain.type.EvalCleanupOutcome;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.workspace.application.service.WorkspaceService;
import com.bifos.assistant.workspace.domain.WorkspaceDeleteRejected;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 평가 문항이 대화 밖에 만든 것을 종류마다 되돌리고, 이미 없는 것은 끝난 것으로, 모르는 종류나 다른 거절은 다시 비울 것으로 남기는지 본다. */
class EvalMadeCleanerTest {

    private static final CurrentUser USER = new CurrentUser(7L, "evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);
    private static final String KNOWLEDGE_ID = "11";

    private final ArtifactVaultService vault = mock(ArtifactVaultService.class);
    private final WorkspaceService workspace = mock(WorkspaceService.class);
    private final TaskKnowledge knowledge = mock(TaskKnowledge.class);
    private final EvaluationMemories memories = mock(EvaluationMemories.class);
    private final EvalMadeCleaner cleaner = new EvalMadeCleaner(vault, workspace, knowledge, memories);


    @BeforeEach
    void setUp() {
        when(workspace.deleteFile(USER, "eval.md")).thenReturn(true);
    }


    @Test
    @DisplayName("내 파일 항목, 작업 폴더 파일, 개인 요령을 종류마다 그 서비스로 지우고 모두 되돌렸다고 답한다. 작업 폴더는 파일만 지우는 길을 쓴다")
    void cleansEachKind() {
        boolean all = cleaner.clean(USER, List.of(new MadeThing(EvalMadeCleaner.VAULT_ITEM, "55"), new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, "eval.md"),
            new MadeThing(EvalMadeCleaner.TASK_KNOWLEDGE, KNOWLEDGE_ID)));

        assertThat(all).isTrue();
        verify(vault).delete(7L, 55L);
        verify(workspace).deleteFile(USER, "eval.md");
        verify(workspace, never()).delete(any(), any());
        verify(knowledge).delete(USER, 11L);
    }


    @Test
    @DisplayName("이미 지워져 없다는 거절은 끝난 것으로 보아, 다시 비우기가 같은 줄을 여러 번 돌아도 끝난다")
    void alreadyGoneIsDone() {
        doThrow(new ApiException(ErrorCode.ARTIFACT_NOT_FOUND, "gone")).when(vault).delete(7L, 55L);
        doThrow(new ApiException(ErrorCode.MEMORY_NOT_FOUND, "gone")).when(knowledge).delete(USER, 11L);

        assertThat(cleaner.clean(USER, List.of(new MadeThing(EvalMadeCleaner.VAULT_ITEM, "55"), new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, "eval.md"),
            new MadeThing(EvalMadeCleaner.TASK_KNOWLEDGE, KNOWLEDGE_ID)))).isTrue();
    }


    @Test
    @DisplayName("준비한 기억은 번호로 지우고, 지우지 못하면 나머지를 계속 되돌린 뒤 다시 비우도록 거짓을 돌려준다")
    void erasesPreparedMemory() {
        List<MadeThing> made = List.of(new MadeThing(EvalMadeCleaner.MEMORY, "21"), new MadeThing(EvalMadeCleaner.MEMORY, "22"));
        assertThat(cleaner.clean(USER, made)).isTrue();
        verify(memories).erase(USER, 21L);

        doThrow(new ApiException(ErrorCode.FORBIDDEN, "no")).when(memories).erase(USER, 21L);
        assertThat(cleaner.clean(USER, made)).isFalse();
        verify(memories, times(2)).erase(USER, 22L);
    }


    @Test
    @DisplayName("작업 폴더 이름을 비울 때 같은 이름의 내 파일 항목은 찾아 지우지 않는다. 문항 전부터 있던 항목일 수 있어, 가져오기가 새로 만들었다고 적은 항목만 지운다")
    void workspacePathKeepsExistingVaultItems() {
        assertThat(cleaner.clean(USER, List.of(new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, "eval.md")))).isTrue();

        verify(vault, never()).delete(any(), anyLong());
    }


    @Test
    @DisplayName("가져올 이름의 자리에 폴더가 있으면(파일만 지우는 길이 거짓) 문항이 만든 것이 아니라 그 안의 것을 지우지 않고 끝난 것으로 본다")
    void keepsDirectoryWithTheName() {
        when(workspace.deleteFile(USER, "eval.md")).thenReturn(false);

        assertThat(cleaner.clean(USER, List.of(new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, "eval.md")))).isTrue();

        verify(workspace, never()).delete(any(), any());
    }


    @Test
    @DisplayName("다른 거절로 하나를 되돌리지 못해도 나머지를 계속 되돌리고, 다시 비우도록 거짓을 돌려준다")
    void otherFailureKeepsGoing() {
        when(workspace.deleteFile(USER, "eval.md")).thenThrow(new ApiException(ErrorCode.WORKSPACE_DELETE_UNAVAILABLE, "off"));

        boolean all = cleaner.clean(USER, List.of(new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, "eval.md"),
            new MadeThing(EvalMadeCleaner.TASK_KNOWLEDGE, KNOWLEDGE_ID)));

        assertThat(all).isFalse();
        verify(knowledge).delete(USER, 11L);
    }


    @Test
    @DisplayName("형식 오류로 거절된 파일은 기록해 다시 보내지 않고 다른 항목의 일시 실패는 다시 정리한다")
    void neverRetriesRejectedWorkspacePath() {
        when(workspace.deleteFile(USER, "eval.md")).thenThrow(new WorkspaceDeleteRejected());
        doThrow(new IllegalStateException("temporary")).doNothing().when(knowledge).delete(USER, 11L);
        List<MadeThing> made = new ArrayList<>(List.of(
            new MadeThing(EvalMadeCleaner.WORKSPACE_PATH, "eval.md"),
            new MadeThing(EvalMadeCleaner.TASK_KNOWLEDGE, KNOWLEDGE_ID)));
        List<MadeThing> rejected = new ArrayList<>();

        assertThat(cleaner.clean(USER, made, rejected::add)).isEqualTo(EvalCleanupOutcome.RETRY);
        assertThat(rejected).containsExactly(new MadeThing(EvalMadeCleaner.REJECTED_WORKSPACE_PATH, "eval.md"));
        made.addAll(rejected);
        assertThat(cleaner.clean(USER, made, rejected::add)).isEqualTo(EvalCleanupOutcome.REJECTED);

        verify(workspace, times(1)).deleteFile(USER, "eval.md");
        verify(knowledge, times(2)).delete(USER, 11L);
    }


    @Test
    @DisplayName("모르는 종류는 되돌리지 못한 것으로 보아, 그 종류를 아는 버전이 다시 비우게 거짓을 돌려준다")
    void unknownKindIsNotDone() {
        assertThat(cleaner.clean(USER, List.of(new MadeThing("later-kind", "1")))).isFalse();
    }

}
