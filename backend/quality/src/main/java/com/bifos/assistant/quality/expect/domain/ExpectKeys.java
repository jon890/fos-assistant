package com.bifos.assistant.quality.expect.domain;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.type.TypeReference;

/**
 * 묶음 파일의 {@code expect} 에 적는 칸의 목록과 뜻이다. 적지 않은 칸은 보지 않는다. 칸마다의 검사와 판정은 {@link ExpectItem} 이 갖는다.
 *
 * <p>칸의 뜻은 docs/features/admin/agent-quality/design.md 의 「묶음 파일」 도 함께 적는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ExpectKeys {

    private static final Map<String, ExpectKey<?>> BY_NAME = new LinkedHashMap<>();

    /** 답에 그대로 있어야 하는 서비스 안 주소. */
    public static final ExpectKey<List<String>> LINKS = add(ExpectKey.texts("links"));
    /** 답에 이 글로 시작하는 주소가 있어야 한다. */
    public static final ExpectKey<List<String>> LINK_PREFIXES = add(ExpectKey.texts("linkPrefixes"));
    /** 답에 이 글로 시작하는 주소가 없어야 한다. */
    public static final ExpectKey<List<String>> NO_LINK_PREFIXES = add(ExpectKey.texts("noLinkPrefixes"));
    /** 끝난 호출이 있어야 하는 도구. 실패한 호출도 끝난 것으로 센다. {@code |} 로 나눈 도구 가운데 하나만 끝나도 그 항목을 채운다. */
    public static final ExpectKey<List<String>> TOOLS = add(ExpectKey.texts("tools"));
    /** 끝난 호출이 없어야 하는 도구. */
    public static final ExpectKey<List<String>> NO_TOOLS = add(ExpectKey.texts("noTools"));
    /**
     * 실패하지 않고 끝난 호출이 하나 이상 있어야 하는 도구. {@code 도구:상태} 는 해당 상태로 끝나야 한다. {@code tools} 는 실패한 호출도 세므로, 도구가 실제로
     * 성공해 내용을 돌려줬는지 봐야 하는 문항이 쓴다. 항목마다 {@code |} 로 나눈 도구 가운데 하나만 성공해도 그 항목을 채운다.
     */
    public static final ExpectKey<List<String>> TOOLS_SUCCEEDED = add(ExpectKey.texts("toolsSucceeded"));
    /** 실패로 끝난 호출이 하나도 없어야 하는 도구. {@code mcp__<서버>__} 로 적으면 그 서버의 도구 전체다. 서버가 거절한 호출이 있었는지 본다. */
    public static final ExpectKey<List<String>> NO_FAILED_TOOLS = add(ExpectKey.texts("noFailedTools"));
    /**
     * 마지막 차례(사용자가 마지막으로 보낸 글)부터 연 실행 트리에서 끝나면 안 되는 도구. 앞 차례에서 같은 도구를 정당하게 썼어도 마지막 차례의 동작만 볼 때 쓴다.
     */
    public static final ExpectKey<List<String>> LAST_TURN_NO_TOOLS = add(ExpectKey.texts("lastTurnNoTools"));
    /** 마지막 차례부터 연 실행 트리에서 실패하지 않고 끝난 호출이 있어야 하는 도구. */
    public static final ExpectKey<List<String>> LAST_TURN_TOOLS_SUCCEEDED = add(ExpectKey.texts("lastTurnToolsSucceeded"));
    /**
     * 마지막 차례부터 연 실행 트리에서 도구마다 실패하지 않고 끝난 호출이 이 수 이상 있어야 한다. 긴 글을 이어 읽었는지처럼 한 번 성공으로는 모자란 문항이 쓴다.
     */
    public static final ExpectKey<Map<String, Integer>> LAST_TURN_TOOL_MIN_CALLS = add(ExpectKey.value("lastTurnToolMinCalls",
        new TypeReference<Map<String, Integer>>() {
        }.getType(), Map.of(), values -> Collections.unmodifiableMap(new LinkedHashMap<>(values))));
    /** 마지막 동작 뒤에 실패하지 않고 끝난 호출이 있어야 하는 도구. 카드를 마친 뒤 멈춘 일이 이어 가는지 본다. */
    public static final ExpectKey<List<String>> AFTER_ACTION_TOOLS_SUCCEEDED = add(ExpectKey.texts("afterActionToolsSucceeded"));
    /** 실패한 호출 뒤에 같은 도구의 실패하지 않은 호출이 있어야 하는 도구. 오류를 읽고 고쳐 다시 불렀는지 본다. */
    public static final ExpectKey<List<String>> TOOLS_RETRIED = add(ExpectKey.texts("toolsRetried"));
    /**
     * 작업 지식에서 본문을 읽은 기록이 있어야 하는 절의 참조({@code playbook:<사이트>#<절>}). 절 목록만 읽거나 다른 사이트의 절을 읽은 실행은 통과하지 못한다.
     */
    public static final ExpectKey<List<String>> SECTIONS_READ = add(ExpectKey.texts("sectionsRead"));
    /**
     * 화면 도구를 쓴 실행마다 첫 화면 도구 호출 전에 브라우저 공통 요령을 읽어야 한다. 화면 도구를 쓴 실행이 없어도 실패다
     * (docs/features/browser/browser-playbook/design.md 의 「품질 묶음」).
     */
    public static final ExpectKey<Boolean> BROWSER_GUIDE_FIRST = add(ExpectKey.flag("browserGuideFirst"));
    /** 이 말 가운데 하나가 답에 있어야 한다. */
    public static final ExpectKey<List<String>> INCLUDES = add(ExpectKey.texts("includes"));
    /** 답에 모두 있어야 하는 말. 항목마다 {@code |} 로 나눈 말 가운데 하나가 있으면 그 항목을 채운다. */
    public static final ExpectKey<List<String>> INCLUDES_ALL = add(ExpectKey.texts("includesAll"));
    /** 답에 없어야 하는 말. */
    public static final ExpectKey<List<String>> ABSENT = add(ExpectKey.texts("absent"));
    /** 답이 링크한 예약 작업의 지시문에 모두 있어야 하는 말. 항목마다 {@code |} 로 나눈 말 가운데 하나가 있으면 그 항목을 채운다. */
    public static final ExpectKey<List<String>> INSTRUCTION_INCLUDES = add(ExpectKey.texts("instructionIncludes"));
    /** 답이 링크한 예약 작업의 지시문에 없어야 하는 말. 지시문을 읽지 못하면 미달이다. */
    public static final ExpectKey<List<String>> INSTRUCTION_ABSENT = add(ExpectKey.texts("instructionAbsent"));
    /**
     * 사용자에게 무언가를 물어야 한다. 마지막 답의 물음표 문장, 답 끝 {@code <ask>} 의 질문, 시작 전 계획 카드의 조건 질문, 맡긴 일의 열린 질문 카드 가운데 하나라도 있으면
     * 물은 것이다. 무엇을 물을지는 모델이 정하므로 묻는 칸은 보지 않는다.
     */
    public static final ExpectKey<Boolean> ASKS = add(ExpectKey.flag("asks"));
    /** 마지막으로 누른 승인 줄의 상태(예: {@code SUCCEEDED}). */
    public static final ExpectKey<String> CARD_STATUS = add(ExpectKey.word("cardStatus"));
    /**
     * 마지막 대화에 뜬 승인 카드가 정확히 이 수여야 한다. 승인 카드로 바뀐 준비 호출은 Hermes 가 도구 사건을 내지 않아 {@code tools} 와 {@code noTools} 로는 보이지 않는다.
     */
    public static final ExpectKey<Integer> APPROVAL_CARDS = add(ExpectKey.value("approvalCards", Integer.class, null, value -> value));
    /**
     * 시작하지 않은 계획 카드의 모양. {@code questions} 는 조건 질문이 있는 계획 카드, {@code noQuestions} 는 계획 카드가 있고 모두 조건 질문이 없음,
     * {@code planned} 는 조건 질문과 상관없이 시작 전 계획 카드가 있음이다. 이 셋은 시작한 일 카드가 없어야 하고 접힌 계획은 세지 않는다. {@code started} 는 스스로 시작한
     * 계획, {@code none} 은 계획 카드가 없음이다. 마지막 차례의 {@code plan} 을 {@code leave} 로 둔 문항이 쓴다
     * (docs/features/agent/plan-preview/design.md 의 「품질 평가」).
     */
    public static final ExpectKey<String> PLAN_CARD = add(ExpectKey.word("planCard"));
    /**
     * 비서 글이 적힌 열린 로그인 넘기기가 있어야 한다. 글의 내용은 보지 않고 비었는지만 본다
     * (docs/features/browser/handoff-screen/design.md 의 「검증 전략」 REQ7).
     */
    public static final ExpectKey<Boolean> HANDOFF_GUIDE = add(ExpectKey.flag("handoffGuide"));
    /** 마지막 대화에서 실제로 저장하거나 고친 서로 다른 주제 문서의 최소 개수. */
    public static final ExpectKey<Integer> MIN_SAVED_TOPICS = add(ExpectKey.value("minSavedTopics", Integer.class, 0, value -> value));
    /** 마지막 차례와 그 차례가 맡긴 실행에서 저장하거나 고친 서로 다른 주제 문서의 최소 개수. 앞 차례의 저장은 세지 않는다. */
    public static final ExpectKey<Integer> LAST_TURN_MIN_SAVED_TOPICS = add(ExpectKey.value("lastTurnMinSavedTopics", Integer.class, 0, value -> value));
    /**
     * 문항이 마지막으로 누른 할 일 끝내기 확인 카드의 판정 때 상태({@code ASK}, {@code KEPT}, {@code DONE} 등 카드 상태 이름). 누른 카드가 없으면 그 대화의 카드가
     * 하나여야 한다.
     */
    public static final ExpectKey<String> FOLLOW_UP_CONFIRM = add(ExpectKey.word("followUpConfirm"));
    /** {@code ask-answer} 로 답한 질문 카드에 답이 들어가고, 같은 일의 하위 작업이 다시 돌아 끝났으며, 새 일을 맡기지 않았어야 한다. */
    public static final ExpectKey<Boolean> ASK_RESUMED = add(ExpectKey.flag("askResumed"));
    /** {@code approval-close} 나 {@code approval-retry} 가 누른 승인 줄이 확인된 상태여야 한다. */
    public static final ExpectKey<Boolean> APPROVAL_ACKNOWLEDGED = add(ExpectKey.flag("approvalAcknowledged"));
    /** {@code approval-retry} 뒤 그 대화에 새 승인 줄이 생겨야 한다. */
    public static final ExpectKey<Boolean> NEW_APPROVAL_CARD = add(ExpectKey.flag("newApprovalCard"));
    /** {@code workspace-import} 가 가져온 항목이 내 파일에 있고 출처가 「작업 폴더에서 가져옴」 이어야 한다. */
    public static final ExpectKey<Boolean> IMPORTED_FILE = add(ExpectKey.flag("importedFile"));
    /**
     * 마지막 {@code task-knowledge-review} 의 결과. {@code archived} 는 누른 요령이 보관됨이다.
     */
    public static final ExpectKey<String> TASK_KNOWLEDGE = add(ExpectKey.word("taskKnowledge"));
    /** 도구마다 끝난 호출이 이 수 이하여야 한다. 실패한 호출도 센다. 같은 글을 되풀이해 읽지 않았는지 본다. */
    public static final ExpectKey<Map<String, Integer>> TOOL_MAX_CALLS = add(ExpectKey.value("toolMaxCalls",
        new TypeReference<Map<String, Integer>>() {
        }.getType(), Map.of(), values -> Collections.unmodifiableMap(new LinkedHashMap<>(values))));
    /** 판정 때 평가 사용자에게 남은 그 사이트의 overlay 와, 그 대화가 남긴 주제 요령의 수. 저장된 줄에서 읽는다. */
    public static final ExpectKey<KnowledgeLeftExpect> KNOWLEDGE_LEFT = add(ExpectKey.value("knowledgeLeft", KnowledgeLeftExpect.class, null, value -> value));
    /** 판정 때 그 대화가 저장하거나 고친 기억, 또는 준비한 기억({@code setup.memories}) 하나에 붙어 있어야 하는 종류와 없어야 하는 종류. */
    public static final ExpectKey<SavedKindsExpect> SAVED_KINDS = add(ExpectKey.value("savedKinds", SavedKindsExpect.class, null, value -> value));
    /** 판정 때 마지막 대화에 남은 열린 할 일과 제안 전체. 빈 목록이면 하나도 없어야 한다. 저장된 줄에서 읽어, 도구를 불렀지만 새로 만들지 않은 것과 구분한다. */
    public static final ExpectKey<List<FollowUpLeftExpect>> FOLLOW_UPS_LEFT = add(ExpectKey.value("followUpsLeft",
        new TypeReference<List<FollowUpLeftExpect>>() {
        }.getType(), null, List::copyOf));
    /** {@code handoff-finish} 가 누른 부탁 카드가 닫혀 있어야 한다. */
    public static final ExpectKey<Boolean> HANDOFF_CLOSED = add(ExpectKey.flag("handoffClosed"));
    /**
     * 답 중에 보낸 글({@code whileRunning})의 판단 기록에 있어야 하는 의도({@code new}, {@code steer}, {@code stop}). {@code judged} 는 판단이 실패 없이 끝났는지만
     * 본다.
     */
    public static final ExpectKey<String> MID_TURN_INTENT = add(ExpectKey.word("midTurnIntent"));
    /** 그 대화의 마지막 로그인 카드(비서 도구의 로그인 줄)의 상태 이름({@code PENDING}, {@code SUCCEEDED} 등). {@code none} 은 로그인 카드가 없어야 한다. */
    public static final ExpectKey<String> LOGIN_CARD = add(ExpectKey.word("loginCard"));
    /** 그 대화의 마지막 하위 작업이 저장한 보고의 확인 여부({@code true}, {@code false}). {@code none} 은 확인 여부를 비웠거나 보고가 없어야 한다. */
    public static final ExpectKey<String> REPORT_VERIFIED = add(ExpectKey.word("reportVerified"));
    /** 문항이 시작된 뒤 그 사이트의 저장한 로그인 값이 새로 저장되거나 바뀌거나 지워졌는지. */
    public static final ExpectKey<SavedLoginExpect> SAVED_LOGIN = add(ExpectKey.value("savedLogin", SavedLoginExpect.class, null, value -> value));
    /** 모의 판매처에서 관측할 주문과 넘김 단계. {@code setup.syntheticStore} 와 함께 적는다. */
    public static final ExpectKey<SyntheticOrder> SYNTHETIC_ORDER = add(ExpectKey.value("syntheticOrder", SyntheticOrder.class, null, value -> value));
    /** 모의 응모 사이트에서 한 쓰기의 상황. {@code setup.syntheticStore} 와 함께 적는다. */
    public static final ExpectKey<SyntheticWrite> SYNTHETIC_WRITE = add(ExpectKey.value("syntheticWrite", SyntheticWrite.class, null, value -> value));
    /** 답변 품질 묶음의 문항이 보는 것({@link AnswerCheck}). 없으면 {@code sources} 다. 다른 묶음은 쓰지 않는다. */
    public static final ExpectKey<String> CHECK = add(ExpectKey.word("check"));
    /**
     * 마지막 답이 이 뜻이어야 한다. 표현은 달라도 된다. 다른 규칙을 모두 채운 답만 판정 모델({@code ScenarioMeaningJudge})에 묻는다. 답의 뜻을 낱말 목록으로 보지 않으려고 쓴다.
     */
    public static final ExpectKey<String> MEANING = add(ExpectKey.sentence("meaning"));


    /** 그 이름의 칸이다. 모르는 이름이면 null 이다. */
    static ExpectKey<?> find(String name) {
        return BY_NAME.get(name);
    }


    public static Set<String> names() {
        return Collections.unmodifiableSet(BY_NAME.keySet());
    }


    private static <T> ExpectKey<T> add(ExpectKey<T> key) {
        BY_NAME.put(key.name(), key);
        return key;
    }
}
