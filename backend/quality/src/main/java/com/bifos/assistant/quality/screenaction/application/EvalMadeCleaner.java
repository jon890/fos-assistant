package com.bifos.assistant.quality.screenaction.application;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.lock.application.BrowserHandovers;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultService;
import com.bifos.assistant.memory.evaluation.application.EvaluationMemories;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.quality.domain.EvalResult.MadeThing;
import com.bifos.assistant.quality.domain.type.EvalCleanupOutcome;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.workspace.application.WorkspaceService;
import com.bifos.assistant.workspace.domain.WorkspaceDeleteRejected;
import com.bifos.assistant.workspace.domain.WorkspaceEntry;
import com.bifos.assistant.workspace.domain.WorkspaceListing;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 평가 문항이 대화 밖에 만든 것({@code made})을 종류마다 되돌린다(docs/features/admin/eval-screen-actions/design.md 의 「비우기」). 판정 직후의 비우기와
 * 다시 비우기가 같은 길로 부른다. 이미 되돌린 것은 끝난 것으로 본다. 하나가 실패해도 나머지를 계속 되돌리고 경고 로그만 남긴다.
 *
 * <p>사람이 쥔 브라우저는 그 대화의 열린 넘기기 카드를 이어 가지 않고 놓은 뒤에 돌려줘야 그 문항의 일이 다시 돌지 않는다. 카드는 이 클래스보다 먼저 도는 대화 비우기
 * ({@code EvalCleaner.cleanQuestion})가 놓는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalMadeCleaner {

    /** 가져온 내 파일 항목. 값은 항목 번호다. 가져오기가 새로 만든 항목만 만든 직후 적는다. */
    public static final String VAULT_ITEM = "vault-item";
    /** 문항이 가져올 작업 폴더 맨 위의 파일 이름. 문항 앞뒤에 지운다. */
    public static final String WORKSPACE_PATH = "workspace-path";
    /** 권한 도우미가 거절한 작업 폴더 파일. 원래 기록과 함께 두어 같은 요청을 다시 보내지 않는다. */
    public static final String REJECTED_WORKSPACE_PATH = "rejected-workspace-path";
    /** 문항 준비가 만든 개인 요령. 값은 요령 번호다. 만든 직후 적는다. 같은 열쇠가 이미 있어 만들지 않았으면 적지 않아, 원래 있던 요령을 지우지 않는다. */
    public static final String TASK_KNOWLEDGE = "task-knowledge";
    /** 문항 준비가 만들 기억의 제목. 만들기 전에 적어, 번호를 적기 전에 멈춰도 지운다. 같은 제목이 이미 있으면 적지 않아, 원래 있던 기억을 지우지 않는다. */
    public static final String MEMORY_TITLE = "memory-title";
    /** 문항 준비가 만든 기억. 값은 기억 번호다. 만든 직후 적는다. 문항이 제목을 고쳐도 이 번호로 지운다. */
    public static final String MEMORY = "memory";
    /** 문항이 「직접 할게요」 로 쥔 브라우저. 값은 가져온 대화의 공개 번호다. */
    public static final String BROWSER_HOLD = "browser-hold";

    private final ArtifactVaultService vault;
    private final WorkspaceService workspace;
    private final TaskKnowledge knowledge;
    private final EvaluationMemories memories;
    private final BrowserHumanHold holds;
    private final BrowserHandovers handovers;


    /**
     * @param conversationsCleaned 문항의 대화 비우기가 끝났다. 거짓이면 넘기기 카드가 남았을 수 있어, 돌려주면 그 카드의 일이 이어 간다. 사람이 쥔 브라우저는 두고
     * 다음 비우기가 다시 본다
     * @return 모두 되돌렸으면 참. 모르는 종류가 있으면 거짓이라, 그 줄은 비우기 끝남을 적지 않고 그 종류를 아는 버전이 다시 비운다
     */
    public boolean clean(CurrentUser user, List<MadeThing> made, boolean conversationsCleaned) {
        return clean(user, made, conversationsCleaned, rejected -> {
        }) == EvalCleanupOutcome.CLEANED;
    }


    /** 삭제 요청이 거절된 파일을 기록하고, 다른 정리에서 일시 실패가 있었는지도 함께 판정한다. */
    public EvalCleanupOutcome clean(CurrentUser user, List<MadeThing> made, boolean conversationsCleaned, Consumer<MadeThing> recordRejection) {
        EvalCleanupOutcome outcome = EvalCleanupOutcome.CLEANED;
        for (MadeThing thing : made) {
            if (REJECTED_WORKSPACE_PATH.equals(thing.kind())) {
                outcome = outcome.and(EvalCleanupOutcome.REJECTED);
                continue;
            }
            try {
                boolean cleaned = switch (thing.kind()) {
                    case VAULT_ITEM -> gone(() -> vault.delete(user.id(), Long.valueOf(thing.id())), ErrorCode.ARTIFACT_NOT_FOUND);
                    case WORKSPACE_PATH -> made.contains(rejectedPath(thing)) || cleanWorkspacePath(user, thing.id());
                    case TASK_KNOWLEDGE -> gone(() -> knowledge.delete(user, Long.valueOf(thing.id())), ErrorCode.MEMORY_NOT_FOUND);
                    case MEMORY_TITLE -> {
                        memories.eraseTitled(user, thing.id());
                        yield true;
                    }
                    case MEMORY -> {
                        // 대화가 지웠거나 합친 기억도 그 메서드가 끝까지 지우고, 이미 없으면 아무것도 하지 않는다
                        memories.erase(user, Long.valueOf(thing.id()));
                        yield true;
                    }
                    case BROWSER_HOLD -> conversationsCleaned && giveBack(user, thing.id());
                    default -> {
                        log.warn("평가 문항이 만든 것의 종류를 몰라 되돌리지 못했다 userId={} kind={}", user.id(), thing.kind());
                        yield false;
                    }
                };
                outcome = outcome.and(EvalCleanupOutcome.of(cleaned));
            } catch (WorkspaceDeleteRejected ex) {
                recordRejection.accept(rejectedPath(thing));
                outcome = outcome.and(EvalCleanupOutcome.REJECTED);
                log.warn("권한 도우미가 평가 파일의 삭제 요청을 거절해 다시 보내지 않는다 userId={}", user.id());
            } catch (RuntimeException ex) {
                outcome = EvalCleanupOutcome.RETRY;
                log.warn("평가 문항이 만든 것을 되돌리지 못했다 userId={} kind={}", user.id(), thing.kind(), ex);
            }
        }
        return outcome;
    }


    private static MadeThing rejectedPath(MadeThing thing) {
        return new MadeThing(REJECTED_WORKSPACE_PATH, thing.id());
    }


    /**
     * 작업 폴더 맨 위의 그 이름의 파일을 지운다. 없으면 끝난 것이고, 같은 이름이 폴더면 문항이 만든 것이 아니라 지우지 않는다. 확인과 지우기 사이에 폴더로 바뀌는 경우의
     * 동작은 {@link WorkspaceService#deleteFile} 이 갖는다. 문항 준비가 가져오기 전에, 비우기가 문항 뒤에 부른다.
     *
     * @return 지웠거나 없으면 참. 그 이름이 파일이 아니면 거짓
     */
    static boolean deleteWorkspaceFile(WorkspaceService workspace, CurrentUser user, String name) {
        return workspace.deleteFile(user, name);
    }


    /** 작업 폴더 맨 위 목록이다. 화면처럼 쪽마다 읽는다. 폴더가 아직 없으면 빈 목록이다. */
    static List<WorkspaceEntry> topLevel(WorkspaceService workspace, CurrentUser user) {
        List<WorkspaceEntry> entries = new ArrayList<>();
        String cursor = null;
        do {
            WorkspaceListing page = workspace.list(user, "", cursor);
            entries.addAll(page.entries());
            cursor = page.truncated() ? page.nextCursor() : null;
        } while (cursor != null);
        return entries;
    }


    /**
     * 문항이 가져올 작업 폴더 파일을 지운다. 같은 이름의 폴더는 문항이 만든 것이 아니라 두고 끝난 것으로 본다. 내 파일 항목은 이 이름으로 찾지 않는다. 같은 이름의 항목이
     * 문항 전부터 있었을 수 있어, 가져오기가 새로 만들었다고 적은 {@link #VAULT_ITEM} 만 지운다.
     */
    private boolean cleanWorkspacePath(CurrentUser user, String name) {
        if (!deleteWorkspaceFile(workspace, user, name)) {
            log.warn("평가 문항이 가져올 이름이 작업 폴더의 폴더라 지우지 않았다 userId={}", user.id());
        }
        return true;
    }


    /**
     * 이 문항이 쥔 사람 차지만 돌려준다. 회수한 대화를 서버가 잊었으면(재기동) 그래도 돌려준다. 다른 대화에서 쥔 것은 다음 문항이나 사람의 것이라 둔다.
     */
    private boolean giveBack(CurrentUser user, String conversationPublicId) {
        if (!holds.held(user.id())) {
            return true;
        }
        Optional<String> origin = holds.heldFrom(user.id());
        if (origin.isEmpty() || origin.get().equals(conversationPublicId)) {
            handovers.giveBack(user.id(), null);
        }
        return true;
    }


    /** 지우기를 하고, 이미 없다는 거절은 끝난 것으로 본다. 다른 거절은 그대로 던진다. */
    private static boolean gone(Runnable delete, ErrorCode missing) {
        try {
            delete.run();
        } catch (ApiException ex) {
            if (ex.code() != missing) {
                throw ex;
            }
        }
        return true;
    }
}
