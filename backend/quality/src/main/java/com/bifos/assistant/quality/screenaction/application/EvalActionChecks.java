package com.bifos.assistant.quality.screenaction.application;

import com.bifos.assistant.mcp.tool.taskknowledge.application.dto.TaskKnowledgeWriteArguments;
import com.bifos.assistant.mcp.tool.memory.application.McpMemoryRemember;
import com.bifos.assistant.chat.artifact.domain.VaultFileType;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.quality.domain.EvalAction;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalFollowUpSetup;
import com.bifos.assistant.quality.domain.EvalMemorySetup;
import com.bifos.assistant.quality.domain.EvalTaskKnowledgeSetup;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.expect.domain.SlotNames;
import com.bifos.assistant.quality.question.domain.InvalidDefinitionException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * 묶음을 읽을 때 차례 동작과 문항 준비의 칸을 검사한다(docs/features/admin/eval-screen-actions/design.md 의 「차례 동작」, 「문항 준비」).
 * 틀리면 묶음 읽기와 같은 {@link InvalidDefinitionException} 을 던지고, 부른 쪽이 그 문항만 반영하지 않거나 건너뛴다.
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
        EvalActionType.TASK_KNOWLEDGE_REVIEW, Set.of("action", "item"),
        EvalActionType.HANDOFF_FINISH, Set.of());
    /** {@code expect.taskKnowledge} 의 값이다. */
    public static final String ARCHIVED = "archived";


    /**
     * 차례 동작의 칸이 종류에 맞는다. 틀린 동작은 문항이 돌 때가 아니라 문항을 반영하고 읽을 때 막는다.
     *
     * @param name 묶음 파일 이름
     * @param field 문항 안에서 이 동작의 자리
     */
    public void action(String name, String field, EvalQuestion question, EvalTurn turn, EvalAction action) {
        String questionId = question.id();
        if (action.type() == null) {
            throw invalid(name, field + ".type", "question " + questionId + " has an action without type");
        }
        String type = action.type().key();
        if (!FIELDS.get(action.type()).containsAll(setFields(action))) {
            throw invalid(name, field, "question " + questionId + " has a " + type + " action with fields it does not read");
        }
        switch (action.type()) {
            case FOLLOW_UP_CONFIRM -> {
                if (!EvalAction.DONE.equals(action.press()) && !EvalAction.KEEP.equals(action.press())) {
                    throw invalid(name, field + ".press", "question " + questionId + " has a " + type + " action without press done or keep");
                }
            }
            case ASK_ANSWER -> {
                boolean pickValid = action.pick() != null && (EvalAction.RECOMMENDED.equals(action.pick())
                    || EvalAction.NOT_RECOMMENDED.equals(action.pick()) || ORDINAL.matcher(action.pick()).matches());
                boolean textValid = action.text() != null && !action.text().isBlank();
                if (pickValid == textValid || action.pick() != null && !pickValid) {
                    throw invalid(name, field, "question " + questionId + " has a " + type + " action that needs exactly one valid pick or text");
                }
                if (turn.delegatedAsk() != null && turn.delegatedAsk().answer() != null) {
                    // 같은 질문 카드에 두 번 답하게 된다
                    throw invalid(name, field, "question " + questionId + " answers the delegated question twice");
                }
            }
            case WORKSPACE_IMPORT -> {
                // 작업 폴더 맨 위의 파일 하나만 가리킨다. 가져오기가 받지 않는 형식이면 문항이 늘 동작 실패로 끝난다
                String file = action.name();
                if (file == null || file.isBlank() || file.contains("/") || file.startsWith(".") || VaultFileType.of(file).isEmpty()) {
                    throw invalid(name, field + ".name", "question " + questionId + " has a " + type + " action without a top-level file name the vault keeps");
                }
            }
            case TASK_KNOWLEDGE_REVIEW -> review(name, field, question, action);
            case APPROVAL_UNEXECUTED, APPROVAL_CLOSE, APPROVAL_RETRY, HANDOFF_FINISH -> {
                // 읽는 칸이 없다. 위에서 다른 칸이 없는 것을 봤다
            }
        }
    }


    /** 보관은 준비의 요령 하나를 적는다. */
    private static void review(String name, String field, EvalQuestion question, EvalAction action) {
        boolean itemValid = action.item() != null && action.item() >= 1 && action.item() <= question.setup().taskKnowledge().size();
        if (!itemValid || !EvalAction.ARCHIVE.equals(action.action())) {
            throw invalid(name, field, "question " + question.id() + " has a task-knowledge-review action that does not archive a prepared item");
        }
    }


    /**
     * 준비할 개인 요령은 비서의 작업 지식 쓰기 도구와 같은 모양을 지키고, 비밀값이 없으며, 서로 겹치지 않는다. 사이트 이름도 구역 이름과 같은 모양이어야 열쇠에서 사이트를
     * 다시 읽을 수 있다. overlay 줄의 크기는 설정값이라 준비할 때 본다. 준비할 기억도 비서의 기억 도구와 같은 길이를 지키고 제목이 겹치지 않는다.
     */
    public void setup(String name, EvalQuestion question) {
        Set<String> keys = new HashSet<>();
        for (int index = 0; index < question.setup().taskKnowledge().size(); index++) {
            EvalTaskKnowledgeSetup item = question.setup().taskKnowledge().get(index);
            boolean valid = item.forSite() ? siteItem(item) : topicItem(item);
            if (!valid || !keys.add(item.name())) {
                throw invalid(name, "setup.taskKnowledge[" + index + "]", "question " + question.id() + " prepares task knowledge that the write tool would refuse or repeats a key");
            }
        }
        Set<String> titles = new HashSet<>();
        for (int index = 0; index < question.setup().memories().size(); index++) {
            EvalMemorySetup item = question.setup().memories().get(index);
            if (!memory(item) || !titles.add(item.title())) {
                throw invalid(name, "setup.memories[" + index + "]", "question " + question.id() + " prepares a memory that the memory tool would refuse or repeats a title");
            }
        }
        for (int index = 0; index < question.setup().followUps().size(); index++) {
            if (!followUp(question.setup().followUps().get(index))) {
                throw invalid(name, "setup.followUps[" + index + "]", "question " + question.id() + " prepares a follow-up with an unusable title or days");
            }
        }
        // 준비가 없으면 자리가 비어 문항이 조용히 건너뛰어진다
        if (question.setup().followUps().isEmpty() && Stream.concat(question.turns().stream().map(EvalTurn::text),
            Stream.of(Objects.toString(question.expect()))).anyMatch(EvalActionChecks::usesFollowUpDay)) {
            throw invalid(name, "setup.followUps", "question " + question.id() + " uses a follow-up day without setup.followUps");
        }
    }


    /** 닫은 날은 남긴 날보다 앞설 수 없다. */
    private static boolean followUp(EvalFollowUpSetup item) {
        return filled(item.title(), FollowUpService.TITLE_MAX) && item.madeDaysAgo() != null && item.closedDaysAgo() != null
            && item.closedDaysAgo() >= 0 && item.closedDaysAgo() <= item.madeDaysAgo()
            && !MemorySecrets.present(item.title());
    }


    private static boolean usesFollowUpDay(String text) {
        return text.contains("{" + SlotNames.FOLLOW_UP_MADE_ON + "}") || text.contains("{" + SlotNames.FOLLOW_UP_CLOSED_ON + "}");
    }


    /** 그룹이 바꾼 영역 목록은 준비할 때 다시 본다. 개인 지식 영역은 기억 항목을 두지 않아 기본 목록에 없다. */
    private static boolean memory(EvalMemorySetup item) {
        return filled(item.title(), McpMemoryRemember.MEMORY_TITLE_MAX) && filled(item.content(), McpMemoryRemember.MEMORY_CONTENT_MAX)
            && item.collection() != null && MemoryCollection.DEFAULT_KEYS.contains(item.collection()) && !MemorySecrets.present(item.title(), item.content());
    }


    private static boolean siteItem(EvalTaskKnowledgeSetup item) {
        return item.topic() == null && item.title() == null && item.content() == null
            && shaped(item.site(), TaskKnowledgeWriteArguments.SELECTOR_MAX) && shaped(item.section(), TaskKnowledgeWriteArguments.SECTION_MAX)
            // 사이트와 구역을 합친 열쇠가 저장 칸에 들어가야 준비 중 저장 예외가 나지 않는다
            && item.name().length() <= TaskKnowledge.DOCUMENT_KEY_MAX
            && !MemorySecrets.present(item.name())
            && !item.overlay().isEmpty() && item.overlay().stream().allMatch(line -> line.kind() != null && line.mode() != null
                && filled(line.about(), TaskKnowledge.CONTENT_MAX) && filled(line.text(), TaskKnowledge.CONTENT_MAX)
                && !MemorySecrets.present(line.about(), line.text()));
    }


    private static boolean topicItem(EvalTaskKnowledgeSetup item) {
        return item.section() == null && item.overlay().isEmpty() && filled(item.topic(), TaskKnowledgeWriteArguments.SELECTOR_MAX)
            && filled(item.title(), TaskKnowledge.TITLE_MAX) && filled(item.content(), TaskKnowledge.CONTENT_MAX)
            && !MemorySecrets.present(item.topic(), item.title(), item.content());
    }


    private static Set<String> setFields(EvalAction action) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("press", action.press());
        fields.put("pick", action.pick());
        fields.put("text", action.text());
        fields.put("name", action.name());
        fields.put("action", action.action());
        fields.put("item", action.item());
        Set<String> set = new HashSet<>();
        fields.forEach((key, value) -> {
            if (Objects.nonNull(value)) {
                set.add(key);
            }
        });
        return set;
    }


    private static boolean shaped(String value, int max) {
        return value != null && value.length() <= max && TaskKnowledgeWriteArguments.SECTION.matcher(value).matches();
    }


    private static boolean filled(String value, int max) {
        return value != null && !value.isBlank() && value.length() <= max;
    }


    private static InvalidDefinitionException invalid(String name, String field, String reason) {
        return new InvalidDefinitionException(name, field, reason);
    }
}
