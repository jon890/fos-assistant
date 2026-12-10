package com.bifos.assistant.quality.screenaction.application;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.lock.application.BrowserHandovers;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultService;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultPage;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultQuery;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.quality.domain.EvalResult.MadeThing;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.workspace.application.WorkspaceService;
import com.bifos.assistant.workspace.domain.WorkspaceEntry;
import com.bifos.assistant.workspace.domain.WorkspaceEntryKind;
import com.bifos.assistant.workspace.domain.WorkspaceListing;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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

    /** 가져온 내 파일 항목. 값은 항목 번호다. */
    public static final String VAULT_ITEM = "vault-item";
    /** 문항이 가져올 작업 폴더 맨 위의 파일 이름. 문항 앞뒤에 지운다. */
    public static final String WORKSPACE_PATH = "workspace-path";
    /** 문항 준비가 만든 개인 요령. 값은 문서 열쇠다. 만들기 전에 적어, 만든 뒤 적기 전에 멈춰도 다시 비우기가 열쇠로 찾는다. */
    public static final String TASK_KNOWLEDGE = "task-knowledge";
    /** 문항이 「직접 할게요」 로 쥔 브라우저. 값은 가져온 대화의 공개 번호다. */
    public static final String BROWSER_HOLD = "browser-hold";

    /** 가져온 내 파일 항목을 찾을 때 한 번에 읽는 수다. */
    private static final int IMPORT_PAGE = 100;

    private final ArtifactVaultService vault;
    private final ArtifactVaultFinder vaultItems;
    private final WorkspaceService workspace;
    private final TaskKnowledge knowledge;
    private final BrowserHumanHold holds;
    private final BrowserHandovers handovers;


    /**
     * @param conversationsCleaned 문항의 대화 비우기가 끝났다. 거짓이면 넘기기 카드가 남았을 수 있어, 돌려주면 그 카드의 일이 이어 간다. 사람이 쥔 브라우저는 두고
     * 다음 비우기가 다시 본다
     * @return 모두 되돌렸으면 참. 모르는 종류가 있으면 거짓이라, 그 줄은 비우기 끝남을 적지 않고 그 종류를 아는 버전이 다시 비운다
     */
    public boolean clean(CurrentUser user, List<MadeThing> made, boolean conversationsCleaned) {
        boolean all = true;
        for (MadeThing thing : made) {
            try {
                all &= switch (thing.kind()) {
                    case VAULT_ITEM -> gone(() -> vault.delete(user.id(), Long.valueOf(thing.id())), ErrorCode.ARTIFACT_NOT_FOUND);
                    case WORKSPACE_PATH -> cleanWorkspacePath(user, thing.id());
                    case TASK_KNOWLEDGE -> knowledge.personalDocumentId(user, thing.id())
                        .map(id -> gone(() -> knowledge.delete(user, id), ErrorCode.MEMORY_NOT_FOUND))
                        .orElse(true);
                    case BROWSER_HOLD -> conversationsCleaned && giveBack(user, thing.id());
                    default -> {
                        log.warn("평가 문항이 만든 것의 종류를 몰라 되돌리지 못했다 userId={} kind={}", user.id(), thing.kind());
                        yield false;
                    }
                };
            } catch (RuntimeException ex) {
                all = false;
                log.warn("평가 문항이 만든 것을 되돌리지 못했다 userId={} kind={}", user.id(), thing.kind(), ex);
            }
        }
        return all;
    }


    /**
     * 작업 폴더 맨 위의 그 이름의 파일을 지운다. 없으면 끝난 것이다. 같은 이름이 폴더면 문항이 만든 것이 아니라 지우지 않는다. 문항 준비가 가져오기 전에, 비우기가 문항
     * 뒤에 부른다.
     *
     * @return 지웠거나 없으면 참. 그 이름이 파일이 아니면 거짓
     */
    static boolean deleteWorkspaceFile(WorkspaceService workspace, CurrentUser user, String name) {
        Optional<WorkspaceEntry> entry = topLevel(workspace, user).stream().filter(item -> item.name().equals(name)).findFirst();
        if (entry.isEmpty()) {
            return true;
        }
        if (entry.get().kind() != WorkspaceEntryKind.FILE) {
            return false;
        }
        return gone(() -> workspace.delete(user, name), ErrorCode.WORKSPACE_ENTRY_NOT_FOUND);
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
     * 문항이 가져올 작업 폴더 파일을 지우고, 그 이름으로 작업 폴더에서 가져온 내 파일 항목도 지운다. 가져온 뒤 항목을 문항 줄에 적기 전에 멈췄어도 남지 않는다. 평가 사용자의
     * 내 파일만 보므로 사람의 파일은 건드리지 않는다. 같은 이름의 폴더는 문항이 만든 것이 아니라 두고 끝난 것으로 본다.
     */
    private boolean cleanWorkspacePath(CurrentUser user, String name) {
        if (!deleteWorkspaceFile(workspace, user, name)) {
            log.warn("평가 문항이 가져올 이름이 작업 폴더의 폴더라 지우지 않았다 userId={}", user.id());
        }
        Long before = null;
        do {
            ArtifactVaultPage page = vaultItems.page(user.id(), new ArtifactVaultQuery(null, name, null, before, IMPORT_PAGE));
            page.items().stream()
                .filter(entry -> entry.fromWorkspace() && name.equals(entry.item().path()))
                .forEach(entry -> gone(() -> vault.delete(user.id(), entry.item().id()), ErrorCode.ARTIFACT_NOT_FOUND));
            before = page.nextCursor();
        } while (before != null);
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
