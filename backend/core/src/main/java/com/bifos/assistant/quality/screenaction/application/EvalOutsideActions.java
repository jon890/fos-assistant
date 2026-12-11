package com.bifos.assistant.quality.screenaction.application;

import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.lock.application.BrowserHandovers;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactKept;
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
import com.bifos.assistant.quality.domain.EvalTaskKnowledgeSetup;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail;
import com.bifos.assistant.quality.screenaction.application.dto.EvalActionTrail.Review;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.workspace.application.WorkspaceImportService;
import com.bifos.assistant.workspace.application.WorkspaceService;
import com.bifos.assistant.workspace.domain.WorkspaceEntryKind;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 대화 밖에 남는 것을 만들거나 바꾸는 차례 동작과 문항 준비다(docs/features/admin/eval-screen-actions/design.md 의 「차례 동작」 PR2 행, 「문항 준비」).
 * 작업 폴더 가져오기, 개인 요령 정리 후보, 브라우저 가져오기와 돌려주기, 「다 했어요」 가 여기 있다.
 *
 * <p>동작마다 화면 단추의 컨트롤러가 부르는 서비스를 그대로 부른다. 만든 것은 {@link EvalActionTrail#made} 로 문항 줄에 바로 적어, 비우기와 다시 비우기가
 * {@link EvalMadeCleaner} 로 되돌린다. 하지 못하면 까닭을 돌려주고, 서버의 거절({@link ApiException})은 {@link EvalActions} 가 까닭으로 바꾼다.
 */
@Component
@RequiredArgsConstructor
public class EvalOutsideActions {

    private final WorkspaceService workspace;
    private final WorkspaceImportService importer;
    private final ArtifactVaultFinder vault;
    private final TaskKnowledge knowledge;
    private final TaskKnowledgeCleanup cleanup;
    private final PersonalTaskKnowledgeReviews reviews;
    private final UserBrowserService browsers;
    private final BrowserHandovers handovers;
    private final BrowserOwnership owners;
    private final BrowserGiveBackResumer resumer;
    private final ConnectorHandoffRepository handoffs;


    /**
     * 첫 차례 앞에 문항을 준비한다. 가져올 작업 폴더 파일 이름을 먼저 적고 그 이름의 파일을 지워, 앞 평가가 남긴 파일로 거짓 통과하지 않게 한다. 개인 요령을
     * 만들고 모두 정리 후보인지 본다.
     *
     * @return 준비하지 못한 까닭. 했으면 null
     */
    public String prepare(CurrentUser user, EvalQuestion question, EvalActionTrail trail) {
        Set<String> names = new LinkedHashSet<>();
        question.turns().forEach(turn -> turn.actions().stream().filter(action -> action.type() == EvalActionType.WORKSPACE_IMPORT)
            .forEach(action -> names.add(action.name())));
        for (String name : names) {
            trail.made(EvalMadeCleaner.WORKSPACE_PATH, name);
            // 지우지 못하는 거절(지우기를 쓸 수 없는 환경 등)은 그대로 올라가 준비 실패가 된다
            if (!EvalMadeCleaner.deleteWorkspaceFile(workspace, user, name)) {
                return "작업 폴더 맨 위의 " + name + " 이 파일이 아니라 폴더예요";
            }
        }
        for (EvalTaskKnowledgeSetup item : question.setup().taskKnowledge()) {
            KnowledgeResult result = knowledge.prepareForEvaluation(user, item.documentKey(), item.title(), item.content());
            if (result.outcome() != Outcome.CREATED) {
                // 같은 열쇠의 요령이 이미 있으면 문항이 만든 것이 아니라 적지 않는다. 비우기가 원래 있던 요령을 지우지 않는다
                return "개인 요령 " + item.documentKey() + " 을 준비하지 못했어요 " + result.outcome().name();
            }
            // 만든 직후 번호를 적는다. 만든 뒤 적기 전에 멈추면 요령이 남고, 다음 준비가 KEY_EXISTS 로 실패해 알아본다
            trail.made(EvalMadeCleaner.TASK_KNOWLEDGE, String.valueOf(result.memoryId()));
            trail.prepared(result.memoryId());
        }
        List<Long> prepared = trail.prepared();
        if (!prepared.isEmpty()) {
            Set<Long> candidates = cleanup.personalCandidates(knowledge.owned(user)).keySet();
            long missing = prepared.stream().filter(id -> !candidates.contains(id)).count();
            if (missing > 0) {
                // 같은 사이트의 요령 수 기준(overlap-limit)을 낮추거나 올린 환경이다
                return "준비한 개인 요령 " + prepared.size() + "개 가운데 " + missing + "개가 정리 후보가 아니에요";
            }
        }
        return null;
    }


    /**
     * 동작 하나를 한다.
     *
     * @return 하지 못한 까닭. 했으면 null
     */
    public String run(CurrentUser user, Long conversationId, UUID conversationPublicId, EvalAction action, EvalActionTrail trail) {
        return switch (action.type()) {
            case WORKSPACE_IMPORT -> importFile(user, action.name(), trail);
            case TASK_KNOWLEDGE_REVIEW -> review(user, action, trail);
            case BROWSER_TAKEOVER -> {
                requireBrowser();
                // 사람 차지를 먼저 적는다. 적은 뒤 가져오기가 실패하면 비우기가 쥐지 않은 브라우저를 보고 그대로 둔다
                recordHold(conversationPublicId, trail);
                trail.touchedBrowser();
                handovers.takeOver(user.id(), conversationPublicId.toString());
                yield null;
            }
            case BROWSER_GIVE_BACK -> {
                requireBrowser();
                trail.touchedBrowser();
                handovers.giveBack(user.id(), null);
                yield null;
            }
            case HANDOFF_FINISH -> finish(user, conversationId, trail);
            default -> throw new IllegalArgumentException("not an outside action " + action.type());
        };
    }


    /** 작업 폴더 맨 위의 그 이름의 파일 하나를 「내 파일로 가져오기」 한다. 이미 내 파일에 있던 항목이면 문항이 만든 것이 아니라 적지 않는다. */
    private String importFile(CurrentUser user, String name, EvalActionTrail trail) {
        long found = EvalMadeCleaner.topLevel(workspace, user).stream().filter(entry -> entry.kind() == WorkspaceEntryKind.FILE && entry.name().equals(name)).count();
        if (found != 1) {
            return "작업 폴더 맨 위에 " + name + " 파일이 없어요";
        }
        ArtifactKept kept = importer.importFile(user, name);
        if (!kept.already()) {
            trail.made(EvalMadeCleaner.VAULT_ITEM, String.valueOf(kept.item().id()));
        }
        trail.imported(kept.item().id());
        return null;
    }


    /**
     * 준비한 요령을 기억 화면 정리 후보의 「보관」 이나 「합치기」 로 누른다. 후보 목록에 든 요령만 누른다(스펙 DECISION12). 화면처럼 누르기 직전의 버전을 읽어
     * 보낸다.
     */
    private String review(CurrentUser user, EvalAction action, EvalActionTrail trail) {
        List<Long> prepared = trail.prepared();
        Long item = prepared.get(action.item() - 1);
        Long target = action.target() == null ? null : prepared.get(action.target() - 1);
        Set<Long> candidates = cleanup.personalCandidates(knowledge.owned(user)).keySet();
        if (!candidates.contains(item) || target != null && !candidates.contains(target)) {
            return "누를 요령이 정리 후보 목록에 없어요";
        }
        boolean merge = EvalAction.MERGE.equals(action.action());
        int revision = knowledge.personal(user, item).revision();
        Integer targetRevision = target == null ? null : knowledge.personal(user, target).revision();
        reviews.review(user, item, new PersonalTaskKnowledgeReview(revision,
            merge ? PersonalTaskKnowledgeReview.Action.MERGE : PersonalTaskKnowledgeReview.Action.ARCHIVE, target, targetRevision, action.content()));
        trail.reviewed(new Review(action.action(), item, target, action.content()));
        return null;
    }


    /**
     * 그 대화의 열린 부탁 카드 하나를 띠의 「다 했어요」 로 마친다. 비서의 화면 조작이 사람 몫 단계 앞에서 멈춘 카드({@code HUMAN_STEP})만 고른다. 로그인 같은 다른
     * 넘기기 카드를 닫아 거짓 통과하지 않게 한다.
     */
    private String finish(CurrentUser user, Long conversationId, EvalActionTrail trail) {
        List<ConnectorAction> open = handoffs.findOpen(conversationId, user.id()).stream()
            .filter(card -> card.handoff().need() == HandoffNeed.HUMAN_STEP)
            .toList();
        if (open.size() != 1) {
            return open.isEmpty() ? "마칠 부탁 카드가 없어요" : "마칠 부탁 카드가 하나가 아니라 " + open.size() + "장이에요";
        }
        UUID card = open.getFirst().publicId();
        resumer.finish(user, card);
        trail.finished(card);
        return null;
    }


    /** 화면의 브라우저 API 와 같이, 기능이 꺼져 있으면 가져오기와 돌려주기를 거절한다. */
    private void requireBrowser() {
        if (!browsers.enabled()) {
            throw new ApiException(ErrorCode.BROWSER_DISABLED, "user browser is disabled");
        }
    }


    /** {@code workspace-import} 가 가져온 항목이 내 파일에 있고 출처가 작업 폴더인가. */
    public boolean importedFile(CurrentUser user, EvalActionTrail trail) {
        if (trail.imported() == null) {
            return false;
        }
        try {
            return vault.one(user.id(), trail.imported()).fromWorkspace();
        } catch (ApiException ex) {
            return false;
        }
    }


    /** 마지막 정리 후보 단추의 결과다. 보관이면 누른 요령이 보관됐는지, 합치기면 누른 요령이 보관되고 합칠 곳이 합친 본문인지 본다. */
    public String taskKnowledge(CurrentUser user, EvalActionTrail trail) {
        Review review = trail.review();
        if (review == null) {
            return "no-review";
        }
        try {
            Memory item = knowledge.personal(user, review.item());
            if (!EvalAction.MERGE.equals(review.action())) {
                return item.retrieval() == MemoryRetrieval.ARCHIVE ? EvalActionChecks.ARCHIVED : "active";
            }
            Memory target = knowledge.personal(user, review.target());
            if (item.retrieval() != MemoryRetrieval.ARCHIVE || target.retrieval() == MemoryRetrieval.ARCHIVE) {
                return "not-merged:archive";
            }
            return target.content().strip().equals(review.content().strip()) ? EvalActionChecks.MERGED : "not-merged:content";
        } catch (ApiException ex) {
            return "missing";
        }
    }


    /** 그 대화에 열린 넘기기 카드가 있다. 연결 카드는 사람이 브라우저에서 할 일이 아니라 보지 않는다. */
    public boolean handedOff(CurrentUser user, Long conversationId) {
        return handoffs.findOpen(conversationId, user.id()).stream().anyMatch(card -> card.handoff().need() != HandoffNeed.CONNECTION);
    }


    /** 판정 때 평가 사용자 브라우저의 주인이다. 사람 차지를 다시 읽는다. 브라우저 동작이 없던 문항은 읽지 않는다. */
    public String browserOwner(CurrentUser user, EvalActionTrail trail) {
        return trail.browserTouched() ? owners.refreshed(user.id()).name() : "not-observed";
    }


    /**
     * 차례 도중의 「직접 할게요」 다. 이 문항 대화의 비서 일이 브라우저 차례를 쥐었을 때만 가져온다. 같은 평가 사용자의 다른 대화(함께 도는 배포 뒤 확인 등)가 쥔 일은
     * 멈추지 않는다. 사람 차지는 가져오기 전에 한 번만 적는다. 적은 뒤 가져오지 못하면 비우기가 쥐지 않은 브라우저를 보고 그대로 둔다.
     *
     * @return 가져왔으면 참. 아직 그 대화의 일이 쥐지 않았으면 거짓이고, 부르는 쪽이 다시 부른다
     */
    public boolean takeOverDuring(CurrentUser user, Long conversationId, UUID conversationPublicId, EvalActionTrail trail) {
        requireBrowser();
        recordHold(conversationPublicId, trail);
        trail.touchedBrowser();
        return handovers.takeOverWork(user.id(), conversationPublicId.toString(), conversationId);
    }


    /** 그 대화로 쥘 사람 차지를 대화마다 한 번 적는다. 비우기는 대화마다 그 대화에서 쥔 차지만 돌려준다. */
    private static void recordHold(UUID conversationPublicId, EvalActionTrail trail) {
        if (trail.holdOnce(conversationPublicId.toString())) {
            trail.made(EvalMadeCleaner.BROWSER_HOLD, conversationPublicId.toString());
        }
    }


    /** {@code handoff-finish} 가 마친 부탁 카드가 닫혔는가. */
    public boolean handoffClosed(EvalActionTrail trail) {
        return trail.finishedHandoff() != null
            && handoffs.findByPublicId(trail.finishedHandoff()).map(card -> card.handoff().closedAt() != null).orElse(false);
    }
}
