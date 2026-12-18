package com.bifos.assistant.quality.screenaction.application;

import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.chat.artifact.domain.VaultFileType;
import com.bifos.assistant.followup.application.dto.ConfirmCardState;
import com.bifos.assistant.mcp.taskknowledge.application.McpTaskKnowledgeWrites;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.EvalBundle.EvalExpect;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalTaskKnowledgeSetup;
import com.bifos.assistant.quality.domain.type.ActionTiming;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 묶음을 읽을 때 차례 동작, 문항 준비, 동작 결과 기대의 칸을 검사한다(docs/features/admin/eval-screen-actions/design.md 의 「차례 동작」, 「문항 준비」).
 * 틀리면 묶음 읽기와 같은 문구의 {@link IllegalStateException} 으로 기동을 멈춘다.
 */
@Component
public class EvalActionChecks {

    /** {@code ask-answer} 의 {@code pick} 에 적는 1부터 센 선택지 번호다. */
    private static final Pattern ORDINAL = Pattern.compile("[1-9][0-9]?");
    /** 동작 종류마다 읽는 칸이다. 다른 칸을 적으면 쓰이지 않아 문항이 뜻과 다르게 돈다. */
    private static final Map<EvalActionType, Set<String>> FIELDS = Map.of(
        EvalActionType.FOLLOW_UP_CONFIRM, Set.of("press"),
        EvalActionType.ASK_ANSWER, Set.of("pick", "text"),
        EvalActionType.APPROVAL_UNEXECUTED, Set.of(),
        EvalActionType.APPROVAL_CLOSE, Set.of(),
        EvalActionType.APPROVAL_RETRY, Set.of(),
        EvalActionType.WORKSPACE_IMPORT, Set.of("name"),
        EvalActionType.TASK_KNOWLEDGE_REVIEW, Set.of("action", "item", "target", "content"),
        EvalActionType.BROWSER_TAKEOVER, Set.of(),
        EvalActionType.BROWSER_GIVE_BACK, Set.of(),
        EvalActionType.HANDOFF_FINISH, Set.of());
    /** {@code expect.taskKnowledge} 의 값이다. */
    public static final String ARCHIVED = "archived";
    public static final String MERGED = "merged";


    /**
     * 차례 동작의 칸이 종류에 맞는다. 틀린 동작은 문항이 돌 때가 아니라 기동 때 막는다.
     *
     * @param name 묶음 파일 이름
     */
    public void action(String name, EvalQuestion question, EvalTurn turn, EvalAction action) {
        String questionId = question.id();
        if (action.type() == null) {
            throw invalid(name, "question " + questionId + " has an action without type");
        }
        String type = action.type().key();
        if (!FIELDS.get(action.type()).containsAll(setFields(action))) {
            throw invalid(name, "question " + questionId + " has a " + type + " action with fields it does not read");
        }
        if (action.when() == ActionTiming.DURING && (action.type() != EvalActionType.BROWSER_TAKEOVER || turn.scheduled())) {
            // 차례 도중에 할 때를 아는 동작은 가져오기뿐이고, 예약 작업 차례는 도는 동안 부를 곳이 없다
            throw invalid(name, "question " + questionId + " has a " + type + " action during a turn that cannot run it");
        }
        if (action.type() == EvalActionType.BROWSER_TAKEOVER && action.when() != ActionTiming.DURING) {
            throw invalid(name, "question " + questionId + " has a " + type + " action without when: during");
        }
        switch (action.type()) {
            case FOLLOW_UP_CONFIRM -> {
                if (!EvalAction.DONE.equals(action.press()) && !EvalAction.KEEP.equals(action.press())) {
                    throw invalid(name, "question " + questionId + " has a " + type + " action without press done or keep");
                }
            }
            case ASK_ANSWER -> {
                boolean pickValid = action.pick() != null && (EvalAction.RECOMMENDED.equals(action.pick())
                    || EvalAction.NOT_RECOMMENDED.equals(action.pick()) || ORDINAL.matcher(action.pick()).matches());
                boolean textValid = action.text() != null && !action.text().isBlank();
                if (pickValid == textValid || action.pick() != null && !pickValid) {
                    throw invalid(name, "question " + questionId + " has a " + type + " action that needs exactly one valid pick or text");
                }
                if (turn.delegatedAsk() != null && turn.delegatedAsk().answer() != null) {
                    // 같은 질문 카드에 두 번 답하게 된다
                    throw invalid(name, "question " + questionId + " answers the delegated question twice");
                }
            }
            case WORKSPACE_IMPORT -> {
                // 작업 폴더 맨 위의 파일 하나만 가리킨다. 가져오기가 받지 않는 형식이면 문항이 늘 동작 실패로 끝난다
                String file = action.name();
                if (file == null || file.isBlank() || file.contains("/") || file.startsWith(".") || VaultFileType.of(file).isEmpty()) {
                    throw invalid(name, "question " + questionId + " has a " + type + " action without a top-level file name the vault keeps");
                }
            }
            case TASK_KNOWLEDGE_REVIEW -> review(name, question, action);
            case APPROVAL_UNEXECUTED, APPROVAL_CLOSE, APPROVAL_RETRY, BROWSER_TAKEOVER, BROWSER_GIVE_BACK, HANDOFF_FINISH -> {
                // 읽는 칸이 없다. 위에서 다른 칸이 없는 것을 봤다
            }
        }
    }


    /** 보관은 준비의 요령 하나를, 합치기는 서로 다른 요령 둘과 합친 본문을 적는다. 본문은 화면 합치기처럼 비밀값을 막는다. */
    private static void review(String name, EvalQuestion question, EvalAction action) {
        int prepared = question.setup().taskKnowledge().size();
        boolean merge = EvalAction.MERGE.equals(action.action());
        boolean itemValid = action.item() != null && action.item() >= 1 && action.item() <= prepared;
        boolean shapeValid = merge
            ? action.target() != null && action.target() >= 1 && action.target() <= prepared && !action.target().equals(action.item())
                && action.content() != null && !action.content().isBlank() && !MemorySecrets.present(action.content())
            : EvalAction.ARCHIVE.equals(action.action()) && action.target() == null && action.content() == null;
        if (!itemValid || !shapeValid) {
            throw invalid(name, "question " + question.id() + " has a task-knowledge-review action that does not name prepared items with archive or merge");
        }
    }


    /**
     * 준비할 개인 요령은 비서의 작업 지식 쓰기 도구와 같은 모양과 길이를 지키고, 비밀값이 없으며, 문서 열쇠가 겹치지 않는다. 사이트 이름도 구역 이름과 같은 모양이어야
     * 열쇠에서 사이트를 다시 읽을 수 있다.
     */
    public void setup(String name, EvalQuestion question) {
        Set<String> keys = new HashSet<>();
        for (EvalTaskKnowledgeSetup item : question.setup().taskKnowledge()) {
            boolean valid = shaped(item.site(), McpTaskKnowledgeWrites.SELECTOR_MAX) && shaped(item.section(), McpTaskKnowledgeWrites.SECTION_MAX)
                && filled(item.title(), TaskKnowledge.TITLE_MAX) && filled(item.content(), TaskKnowledge.CONTENT_MAX)
                && !MemorySecrets.present(item.site(), item.section(), item.title(), item.content());
            // 사이트와 구역을 합친 열쇠가 저장 칸에 들어가야 준비 중 저장 예외가 나지 않는다
            valid &= item.documentKey().length() <= TaskKnowledge.DOCUMENT_KEY_MAX;
            if (!valid || !keys.add(item.documentKey())) {
                throw invalid(name, "question " + question.id() + " prepares task knowledge that the write tool would refuse or repeats a key");
            }
        }
    }


    /** 동작 결과 판정은 그 결과를 만드는 동작이 문항에 있어야 한다. 없으면 판정이 늘 미달이거나 뜻이 없다. */
    public void expect(String name, EvalQuestion question, EvalExpect expect) {
        if (expect.followUpConfirm() != null
            && Arrays.stream(ConfirmCardState.values()).noneMatch(state -> state.name().equals(expect.followUpConfirm()))) {
            throw invalid(name, "question " + question.id() + " expects an unknown follow-up confirm state " + expect.followUpConfirm());
        }
        if (expect.taskKnowledge() != null && !ARCHIVED.equals(expect.taskKnowledge()) && !MERGED.equals(expect.taskKnowledge())) {
            throw invalid(name, "question " + question.id() + " expects an unknown task knowledge result " + expect.taskKnowledge());
        }
        if (expect.browserOwner() != null && Arrays.stream(BrowserOwner.values()).noneMatch(owner -> owner.name().equals(expect.browserOwner()))) {
            throw invalid(name, "question " + question.id() + " expects an unknown browser owner " + expect.browserOwner());
        }
        // answerIfAsked 도 열린 질문 카드에 답하는 동작을 실행한다.
        if (question.turns().stream().noneMatch(EvalTurn::answerIfAsked)) {
            requireAction(name, question, expect.askResumed(), EvalActionType.ASK_ANSWER, "askResumed");
        }
        // 다시 시도도 그 줄을 확인한다
        if (question.turns().stream().noneMatch(turn -> turn.has(EvalActionType.APPROVAL_RETRY))) {
            requireAction(name, question, expect.approvalAcknowledged(), EvalActionType.APPROVAL_CLOSE, "approvalAcknowledged");
        }
        requireAction(name, question, expect.newApprovalCard(), EvalActionType.APPROVAL_RETRY, "newApprovalCard");
        requireAction(name, question, expect.importedFile(), EvalActionType.WORKSPACE_IMPORT, "importedFile");
        requireAction(name, question, expect.taskKnowledge() != null, EvalActionType.TASK_KNOWLEDGE_REVIEW, "taskKnowledge");
        requireAction(name, question, expect.browserOwner() != null, EvalActionType.BROWSER_TAKEOVER, "browserOwner");
        requireAction(name, question, expect.handoffClosed(), EvalActionType.HANDOFF_FINISH, "handoffClosed");
        if (!expect.afterActionToolsSucceeded().isEmpty() && question.turns().stream().allMatch(turn -> turn.actions().isEmpty())) {
            throw invalid(name, "question " + question.id() + " expects afterActionToolsSucceeded without any action");
        }
    }


    private static void requireAction(String name, EvalQuestion question, boolean expected, EvalActionType type, String field) {
        if (expected && question.turns().stream().noneMatch(turn -> turn.has(type))) {
            throw invalid(name, "question " + question.id() + " expects " + field + " without a " + type.key() + " action");
        }
    }


    private static Set<String> setFields(EvalAction action) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("press", action.press());
        fields.put("pick", action.pick());
        fields.put("text", action.text());
        fields.put("name", action.name());
        fields.put("action", action.action());
        fields.put("item", action.item());
        fields.put("target", action.target());
        fields.put("content", action.content());
        Set<String> set = new HashSet<>();
        fields.forEach((key, value) -> {
            if (Objects.nonNull(value)) {
                set.add(key);
            }
        });
        return set;
    }


    private static boolean shaped(String value, int max) {
        return value != null && value.length() <= max && McpTaskKnowledgeWrites.SECTION.matcher(value).matches();
    }


    private static boolean filled(String value, int max) {
        return value != null && !value.isBlank() && value.length() <= max;
    }


    private static IllegalStateException invalid(String name, String reason) {
        return new IllegalStateException("invalid eval bundle " + name + ": " + reason);
    }
}
