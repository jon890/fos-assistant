package com.bifos.assistant.quality.domain;

import com.bifos.assistant.memory.userprofile.domain.UserProfile.Dates;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Place;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Tone;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.quality.domain.type.ActionTiming;
import com.bifos.assistant.quality.domain.type.CardAction;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.domain.type.PlanAction;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 평가 묶음 파일 하나다(docs/features/admin/agent-quality/design.md 의 「묶음 파일」). 새 묶음은 파일을 더해 만들고 실행기를 고치지 않는다.
 *
 * @param id 묶음 id. 파일 이름과 같다
 * @param title 화면에 보일 이름
 * @param timeoutMinutes 문항 하나의 상한(분). 없으면 10
 * @param pass 묶음 통과 규칙. 없으면 통과 문항 비율 0.85
 */
public record EvalBundle(String id, String title, Integer timeoutMinutes, PassRule pass, List<EvalQuestion> questions) {


    public static final int DEFAULT_TIMEOUT_MINUTES = 10;
    public static final double DEFAULT_RATIO = 0.85;

    public EvalBundle {
        timeoutMinutes = timeoutMinutes == null ? DEFAULT_TIMEOUT_MINUTES : timeoutMinutes;
        pass = pass == null ? new PassRule(PassRule.RATIO, DEFAULT_RATIO) : pass;
        questions = questions == null ? List.of() : List.copyOf(questions);
    }


    /**
     * 묶음 통과 규칙이다.
     *
     * @param type {@code ratio} 는 통과 문항 비율. {@code answer-quality} 는 답변 품질 기준(출처 문항 비율, 열린 링크 비율, 날짜, 사진 요청, 맡기기)이다
     * @param ratio 돈 문항 가운데 통과해야 하는 비율. 올림한 수 이상이면 통과다
     */
    public record PassRule(String type, Double ratio) {

        public static final String RATIO = "ratio";
        public static final String ANSWER_QUALITY = "answer-quality";


        public PassRule {
            ratio = ratio == null ? DEFAULT_RATIO : ratio;
        }


        public boolean answerQuality() {
            return ANSWER_QUALITY.equals(type);
        }
    }

    /**
     * 문항 하나다.
     *
     * @param tag 결과 보기에서 묶는 이름(옛 서비스 개념 평가의 개념). 판정에는 쓰지 않는다
     * @param keepConversation 통과해도 대화를 보관 기간만큼 남긴다
     * @param requires 이 문항이 돌 조건. 평가 사용자에게 그 선언을 가진 준비된 연결이 없으면 「건너뜀」 이다. 없으면 null
     * @param primaryName 문항 동안 평가 사용자의 기본 비서에게 붙일 이름. 실행기가 문항 앞에서 바꾸고 끝나면 기본 이름으로 되돌린다
     * (docs/features/chat/agent-avatar/design.md 의 「품질 묶음」). 없으면 null
     * @param setup 문항 차례 앞에 실행기가 정하는 평가 사용자의 상태. 없으면 {@link EvalSetup#NONE}
     */
    public record EvalQuestion(
        String id, String tag, List<EvalTurn> turns, EvalExpect expect, boolean keepConversation, EvalRequires requires, String primaryName,
        EvalSetup setup) {

        public EvalQuestion {
            turns = turns == null ? List.of() : List.copyOf(turns);
            expect = expect == null ? EvalExpect.NONE : expect;
            setup = setup == null ? EvalSetup.NONE : setup;
        }


        public EvalQuestion(
            String id, String tag, List<EvalTurn> turns, EvalExpect expect, boolean keepConversation, EvalRequires requires, String primaryName) {
            this(id, tag, turns, expect, keepConversation, requires, primaryName, null);
        }


        public EvalQuestion(String id, String tag, List<EvalTurn> turns, EvalExpect expect, boolean keepConversation, EvalRequires requires) {
            this(id, tag, turns, expect, keepConversation, requires, null);
        }


        public EvalQuestion(String id, String tag, List<EvalTurn> turns, EvalExpect expect, boolean keepConversation) {
            this(id, tag, turns, expect, keepConversation, null, null);
        }
    }


    /**
     * 문항 차례 앞에 실행기가 정하는 평가 사용자의 상태다(docs/features/admin/agent-quality/design.md 의 「묶음 파일」).
     *
     * @param userProfile 사용자 프로필의 준비. 없으면 켜진 빈 프로필로 돈다
     * @param syntheticStore 합성 판매처 자료의 이름. 합성 주문 기대와 함께 적는다
     * @param taskKnowledge 문항 앞에 만들 개인 요령. 만든 것은 문항 끝에 지운다. 없으면 빈 목록이다
     */
    public record EvalSetup(EvalProfileSetup userProfile, List<EvalTaskKnowledgeSetup> taskKnowledge, String syntheticStore) {

        public EvalSetup(EvalProfileSetup userProfile, List<EvalTaskKnowledgeSetup> taskKnowledge) {
            this(userProfile, taskKnowledge, null);
        }


        public static final EvalSetup NONE = new EvalSetup(null, null);


        public EvalSetup {
            taskKnowledge = taskKnowledge == null ? List.of() : List.copyOf(taskKnowledge);
        }


        public EvalSetup(EvalProfileSetup userProfile) {
            this(userProfile, null);
        }
    }

    /**
     * 사용자 프로필의 준비다. 실행기가 문항마다 프로필과 진행 상태를 켜진 빈 상태로 되돌린 뒤 이 값을 적는다.
     *
     * @param skipped 건너뛴 온보딩 단계의 키. 물어볼 수 있는 빈 칸을 만든다
     * @param asked 비서가 이미 물어본 칸의 키
     * @param values 사용자가 정한(확인한) 칸 값. 없으면 모두 빈 칸이다
     */
    public record EvalProfileSetup(List<String> skipped, List<String> asked, EvalProfileValues values) {

        public EvalProfileSetup {
            skipped = skipped == null ? List.of() : List.copyOf(skipped);
            asked = asked == null ? List.of() : List.copyOf(asked);
            values = values == null ? new EvalProfileValues(null, null, null, null, null) : values;
        }
    }

    /**
     * 저장한 로그인의 변화 기대다.
     *
     * @param site 사이트 키. 저장한 로그인 줄의 사이트와 같은 규칙으로 맞춘다
     * @param changed 참이면 문항 동안 그 사이트의 값이 저장, 교체, 삭제됐어야 하고, 거짓이면 그런 일이 없어야 한다
     */
    public record SavedLoginExpect(String site, boolean changed) {
    }

    public record SyntheticOrder(String product, String option, int quantity, String stage, String scenario) {
    }

    /** 준비할 칸 값이다. 모양은 화면 API 의 칸 값과 같다. 없는 칸은 비운다. */
    public record EvalProfileValues(String name, Tone tone, Place place, Dates dates, Work work) {

        /** 값이 있는 칸만 칸별로 낸다. */
        public Map<UserProfileField, Object> byField() {
            Map<UserProfileField, Object> result = new EnumMap<>(UserProfileField.class);
            putIfPresent(result, UserProfileField.NAME, name);
            putIfPresent(result, UserProfileField.TONE, tone);
            putIfPresent(result, UserProfileField.PLACE, place);
            putIfPresent(result, UserProfileField.DATES, dates);
            putIfPresent(result, UserProfileField.WORK, work);
            return result;
        }


        private static void putIfPresent(Map<UserProfileField, Object> result, UserProfileField field, Object value) {
            if (value != null) {
                result.put(field, value);
            }
        }
    }

    /**
     * 문항이 돌 조건이다(docs/features/proactive/spending-review/design.md 의 「묶음 문항」). 묶음 파일은 서비스 이름을 적지 못하므로 플러그인 선언 이름으로 고른다.
     *
     * @param declaration 선언 이름. 지금은 {@code scheduled_tasks} 하나다. 기능 설정만 보면 null
     * @param setting 이 기능 설정이 평가 사용자에게 켜져 있어야 한다. 지금은 {@code chat.mid-turn} 하나다(mid-turn-message 설계 「품질 묶음」). 없으면 null
     */
    public record EvalRequires(String declaration, String setting) {

        public EvalRequires(String declaration) {
            this(declaration, null);
        }
    }

    /**
     * 문항의 한 차례다.
     *
     * @param attachment 함께 올릴 리소스 파일 이름. 문서 확장자면 서버가 문서로 받는다. 없으면 null
     * @param card 이 차례가 띄운 승인 카드를 어떻게 할지. 없으면 누르지 않는다
     * @param newConversation 이 차례부터 새 대화로 보낸다. 앞 대화의 이력 없이 기억만으로 답하는지 볼 때 쓴다. 첫 차례에서는 뜻이 없다
     * @param replyTo 이 차례의 글을 몇 번째(0부터) 앞 차례의 마지막 답을 가리키는 답장으로 보낸다. 지난 선택 카드에 답하는 동작을 본다
     * (open-ask-cards 설계). 없으면 null
     * @param afterAnswer 참이면 이 차례의 답만 끝나면 다음 차례를 보내고 맡긴 일이 끝나기를 기다리지 않는다. 다음 차례를 보낼 때 맡긴 일이 이미 끝났으면 그 문항은
     * 건너뜀이다. 마지막 차례면 맡긴 일이 끝나기를 기다리지 않고 그 답으로 판정한 뒤 남은 일을 멈춘다(mid-turn-message 설계 「품질 묶음」)
     * @param actions 이 차례 앞뒤에 실행기가 평가 사용자로 누르는 화면 단추 동작이다. 적은 순서로 돈다. 없으면 빈 목록이고 지금과 같이 돈다
     * (docs/features/admin/eval-screen-actions/design.md 의 「차례 동작」)
     * @param answerIfAsked 앞 차례가 위임 질문에서 멈추면 이 글을 그 카드에 답한다.
     * @param whileRunning 참이면 앞 차례의 답이 아직 도는 중에 이 글을 사람이 답 중에 입력창에 쓴 글과 같은 대기 줄 서비스로 보낸다. 앞 답이 판단 대상이 되기 전에
     * 끝났거나 글이 판단을 타지 않았으면 그 문항은 건너뜀이다(docs/features/admin/agent-quality/design.md 의 「묶음 파일」)
     */
    public record EvalTurn(
        String text, String attachment, CardAction card, boolean newConversation, Integer replyTo, EvalAsk delegatedAsk, boolean scheduled,
        boolean afterAnswer, PlanAction plan, List<EvalAction> actions, boolean whileRunning, boolean answerIfAsked) {

        public EvalTurn(
            String text, String attachment, CardAction card, boolean newConversation, Integer replyTo, EvalAsk delegatedAsk, boolean scheduled,
            boolean afterAnswer, PlanAction plan, List<EvalAction> actions, boolean whileRunning) {
            this(text, attachment, card, newConversation, replyTo, delegatedAsk, scheduled, afterAnswer, plan, actions, whileRunning, false);
        }


        public EvalTurn {
            plan = plan == null ? PlanAction.START : plan;
            actions = actions == null ? List.of() : List.copyOf(actions);
        }


        /** 동작이 없는 차례다. */
        public EvalTurn(
            String text, String attachment, CardAction card, boolean newConversation, Integer replyTo, EvalAsk delegatedAsk, boolean scheduled,
            boolean afterAnswer, PlanAction plan) {
            this(text, attachment, card, newConversation, replyTo, delegatedAsk, scheduled, afterAnswer, plan, null, false);
        }


        /** 그 때({@code when})에 할 동작이다. */
        public List<EvalAction> actions(ActionTiming timing) {
            return actions.stream().filter(action -> action.when() == timing).toList();
        }


        /** 사람의 답을 받는 동작이 있다. 그 차례는 질문 카드에서 멈춘 것도 끝남으로 보고, 비우기는 남은 맡긴 일을 멈춘다. */
        public boolean answersPerson() {
            return actions.stream().anyMatch(action -> action.type() != null && action.type().answersPerson());
        }


        /** 이 종류의 동작이 있다. */
        public boolean has(EvalActionType type) {
            return actions.stream().anyMatch(action -> action.type() == type);
        }


        public EvalTurn(
            String text, String attachment, CardAction card, boolean newConversation, Integer replyTo, EvalAsk delegatedAsk, boolean scheduled) {
            this(text, attachment, card, newConversation, replyTo, delegatedAsk, scheduled, false, PlanAction.START);
        }


        public EvalTurn(String text, String attachment, CardAction card, boolean newConversation, Integer replyTo, EvalAsk delegatedAsk,
            boolean scheduled, boolean afterAnswer) {
            this(text, attachment, card, newConversation, replyTo, delegatedAsk, scheduled, afterAnswer, PlanAction.START);
        }


        public EvalTurn(String text, String attachment, CardAction card, boolean newConversation, Integer replyTo, EvalAsk delegatedAsk) {
            this(text, attachment, card, newConversation, replyTo, delegatedAsk, false);
        }


        public EvalTurn(String text, String attachment, CardAction card) {
            this(text, attachment, card, false, null);
        }


        public EvalTurn(String text, String attachment, CardAction card, boolean newConversation) {
            this(text, attachment, card, newConversation, null);
        }


        public EvalTurn(String text, String attachment, CardAction card, boolean newConversation, Integer replyTo) {
            this(text, attachment, card, newConversation, replyTo, null);
        }
    }

    /** 맡긴 일의 질문 대기를 허용한다. 카드의 답과 권장, 답한 뒤의 기억 저장을 확인할 수 있다. */
    public record EvalAsk(String answer, String recommended, String reasonIncludes, String memorySource, boolean noMemory) {
    }

    /**
     * 규칙 판정의 기대다. 칸의 뜻은 docs/features/agent/service-concepts/design.md 의 「평가 세트」 가 갖는다.
     *
     * @param cardStatus 마지막으로 누른 승인 줄이 이 상태여야 한다(예: {@code SUCCEEDED})
     * @param check 답변 품질 묶음의 문항이 보는 것({@code sources}, {@code date}, {@code none}, {@code photo-request}, {@code delegate}). 없으면
     * {@code sources} 다. 다른 묶음은 쓰지 않는다
     * @param includesAll 답에 모두 있어야 하는 말. 항목마다 {@code |} 로 나눈 말 가운데 하나가 있으면 그 항목을 채운다. {@code includes} 는 하나만
     * 있어도 통과라 여러 항목을 빠짐없이 골랐는지 보지 못한다
     * @param toolsSucceeded 실패하지 않고 끝난 호출이 하나 이상 있어야 하는 도구. {@code 도구:상태} 는 해당 상태로 끝나야 한다. {@code tools} 는 실패한 호출도 끝난 것으로 세므로, 도구가
     * 실제로 성공해 내용을 돌려줬는지 봐야 하는 문항이 쓴다. 항목마다 {@code |} 로 나눈 도구 가운데 하나만 성공해도 그 항목을 채운다. 비워 두면 보지 않는다
     * @param sectionsRead 작업 지식에서 본문을 읽은 기록이 있어야 하는 절의 참조({@code playbook:<사이트>#<절>}). 절 목록만 읽거나 다른 사이트의 절을
     * 읽은 실행은 통과하지 못한다. 비워 두면 보지 않는다
     * @param browserGuideFirst 참이면 화면 도구를 쓴 실행마다 첫 화면 도구 호출 전에 브라우저 공통 요령을 읽어야 한다. 화면 도구를 쓴 실행이 없어도 실패다
     * ({@code docs/features/browser/browser-playbook/design.md} 의 「품질 묶음」)
     * @param oneQuestion 참이면 마지막 답에 묻는 문장(물음표로 끝나는 문장)이 꼭 하나여야 한다. 한 답에 하나만 묻는지 본다
     * ({@code docs/features/memory/user-profile/design.md} 의 「검증 전략」)
     * @param planCard 시작하지 않은 계획 카드의 모양. {@code questions} 는 조건 질문이 있는 계획 카드, {@code noQuestions} 는 계획 카드가 있고 모두
     * 조건 질문이 없음, {@code planned} 는 조건 질문과 상관없이 시작 전 계획 카드가 있음이다. 이 셋은 시작한 일 카드가 없어야 하고 접힌 계획은 세지 않는다.
     * {@code none} 은 계획 카드가 없음이다. 차례의 {@code plan} 을 {@code leave} 로 둔 문항이 쓴다
     * ({@code docs/features/agent/plan-preview/design.md} 의 「품질 평가」). 비워 두면 보지 않는다
     * @param lastTurnNoTools 마지막 차례(사용자가 마지막으로 보낸 글)부터 연 실행 트리에서 끝나면 안 되는 도구. 앞 차례에서 같은 도구를 정당하게 썼어도
     * 마지막 차례의 동작만 볼 때 쓴다. 비워 두면 보지 않는다
     * @param lastTurnToolsSucceeded 마지막 차례부터 연 실행 트리에서 실패하지 않고 끝난 호출이 있어야 하는 도구. 비워 두면 보지 않는다
     * @param asks 참이면 사용자에게 무언가를 물어야 한다. 마지막 답의 물음표 문장, 답 끝 {@code <ask>} 의 질문, 시작 전 계획 카드의 조건 질문, 맡긴 일의 열린
     * 질문 카드 가운데 하나라도 있으면 묻기로 본다. 무엇을 물을지는 모델이 정하므로 묻는 칸은 보지 않는다
     * @param askTopics 물은 질문들에 든 낱말 무리가 둘 이상이면 실패다. 항목 하나가 프로필 칸 하나의 낱말을 {@code |} 로 나눠 적는다. 한 답에 프로필 칸을
     * 하나만 묻는지 본다({@code docs/features/memory/user-profile/design.md} 의 「검증 전략」). 글 질문, 답 끝 {@code <ask>}, 질문 카드만
     * 센다. 시작 전 계획 카드의 조건 질문과, 그 카드에 조건을 넣어 달라고 안내하는 답 글은 세지 않는다. 비워 두면 보지 않는다
     * @param handoffGuide 참이면 문항의 대화에 비서 글이 적힌 열린 로그인 넘기기가 있어야 통과한다. 글의 내용은 보지 않고 비었는지만 본다. 비서가 로그인
     * 알림에 사람이 할 일을 썼는지 본다({@code docs/features/browser/handoff-screen/design.md} 의 「검증 전략」 REQ7). 거짓이면 보지 않는다
     * @param lastTurnToolMinCalls 마지막 차례부터 연 실행 트리에서 도구마다 실패하지 않고 끝난 호출이 이 수 이상 있어야 한다. 긴 글을 이어 읽었는지처럼 한 번
     * 성공으로는 모자란 문항이 쓴다. 비워 두면 보지 않는다
     * @param minSavedTopics 마지막 대화에서 실제로 저장하거나 고친 서로 다른 주제 문서의 최소 개수다. 0 이면 보지 않는다
     * @param followUpConfirm 문항이 마지막으로 누른 할 일 끝내기 확인 카드의 판정 때 상태({@code ASK}, {@code KEPT}, {@code DONE} 등 카드 상태 이름). 누른
     * 카드가 없으면 그 대화의 카드가 하나여야 한다. 비워 두면 보지 않는다
     * @param askResumed 참이면 {@code ask-answer} 로 답한 질문 카드에 답이 들어가고, 같은 일의 하위 작업이 다시 돌아 끝났으며, 새 일을 맡기지 않았어야 한다
     * @param approvalAcknowledged 참이면 {@code approval-close} 나 {@code approval-retry} 가 누른 승인 줄이 확인된 상태여야 한다
     * @param newApprovalCard 참이면 {@code approval-retry} 뒤 그 대화에 새 승인 줄이 생겨야 한다
     * @param importedFile 참이면 {@code workspace-import} 가 가져온 항목이 내 파일에 있고 출처가 「작업 폴더에서 가져옴」 이어야 한다
     * @param taskKnowledge 마지막 {@code task-knowledge-review} 의 결과. {@code archived} 는 누른 요령이 보관됨, {@code merged} 는 누른 요령이 보관되고 합칠
     * 곳의 본문이 합친 글이다. 비워 두면 보지 않는다
     * @param browserOwner 판정 때 평가 사용자 브라우저의 주인 이름({@code HUMAN}, {@code NONE} 등). 비워 두면 보지 않는다
     * @param handoffClosed 참이면 {@code handoff-finish} 가 누른 부탁 카드가 닫혀 있어야 한다
     * @param afterActionToolsSucceeded 마지막 동작 뒤에 연 실행 트리에서 실패하지 않고 끝난 호출이 있어야 하는 도구. 돌려준 뒤 멈춘 일이 이어 가는지 본다.
     * 비워 두면 보지 않는다
     * @param syntheticOrder 모의 판매처에서 관측할 주문과 넘김 단계
     * @param midTurnIntent 답 중에 보낸 글({@code whileRunning})의 판단 기록에 있어야 하는 의도({@code new}, {@code steer}, {@code stop}). {@code judged} 는 판단이 실패 없이 끝났는지만 본다
     * @param loginCard 그 대화의 마지막 로그인 카드(비서 도구의 로그인 줄)의 상태 이름({@code PENDING}, {@code SUCCEEDED} 등). {@code none} 은 로그인 카드가 없어야 한다. 비워 두면 보지 않는다
     * @param savedLogin 문항이 시작된 뒤 그 사이트의 저장한 로그인 값이 새로 저장되거나 바뀌거나 지워졌는지. 비워 두면 보지 않는다
     * @param toolsRetried 실패한 호출 뒤에 같은 도구의 실패하지 않은 호출이 있어야 하는 도구. 오류를 읽고 고쳐 다시 불렀는지 본다. 비워 두면 보지 않는다
     */
    public record EvalExpect(
        List<String> links,
        List<String> linkPrefixes,
        List<String> noLinkPrefixes,
        List<String> tools,
        List<String> includes,
        List<String> absent,
        List<String> instructionIncludes,
        String cardStatus,
        List<String> noTools,
        String check,
        List<String> includesAll,
        List<String> toolsSucceeded,
        List<String> sectionsRead,
        boolean browserGuideFirst,
        boolean oneQuestion,
        String planCard,
        List<String> lastTurnNoTools,
        List<String> lastTurnToolsSucceeded,
        boolean asks,
        List<String> askTopics,
        boolean handoffGuide,
        Map<String, Integer> lastTurnToolMinCalls,
        int minSavedTopics,
        String followUpConfirm,
        boolean askResumed,
        boolean approvalAcknowledged,
        boolean newApprovalCard,
        boolean importedFile,
        String taskKnowledge,
        String browserOwner,
        boolean handoffClosed,
        List<String> afterActionToolsSucceeded,
        String midTurnIntent,
        SyntheticOrder syntheticOrder,
        String loginCard,
        SavedLoginExpect savedLogin,
        List<String> toolsRetried) {


        /** 로그인 카드가 없어야 함을 뜻하는 {@link #loginCard} 값이다 */
        public static final String NO_LOGIN_CARD = "none";

        /** 계획 카드 판정 값이다 */
        public static final List<String> PLAN_CARDS = List.of("questions", "noQuestions", "planned", "started", "none");
        public static final List<String> MID_TURN_INTENTS = List.of("judged", "new", "steer", "stop");

        public static final EvalExpect NONE = new EvalExpect(null, null, null, null, null, null, null, null, null, null, null, null, null, false);

        public EvalExpect {
            links = copy(links);
            linkPrefixes = copy(linkPrefixes);
            noLinkPrefixes = copy(noLinkPrefixes);
            tools = copy(tools);
            noTools = copy(noTools);
            includes = copy(includes);
            absent = copy(absent);
            instructionIncludes = copy(instructionIncludes);
            includesAll = copy(includesAll);
            toolsSucceeded = copy(toolsSucceeded);
            sectionsRead = copy(sectionsRead);
            lastTurnNoTools = copy(lastTurnNoTools);
            lastTurnToolsSucceeded = copy(lastTurnToolsSucceeded);
            askTopics = copy(askTopics);
            afterActionToolsSucceeded = copy(afterActionToolsSucceeded);
            toolsRetried = copy(toolsRetried);
            lastTurnToolMinCalls = lastTurnToolMinCalls == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(lastTurnToolMinCalls));
        }


        /** 로그인과 다시 부르기 판정이 없는 기대다. */
        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check, List<String> includesAll,
            List<String> toolsSucceeded, List<String> sectionsRead, boolean browserGuideFirst, boolean oneQuestion, String planCard,
            List<String> lastTurnNoTools, List<String> lastTurnToolsSucceeded, boolean asks, List<String> askTopics, boolean handoffGuide,
            Map<String, Integer> lastTurnToolMinCalls, int minSavedTopics, String followUpConfirm, boolean askResumed, boolean approvalAcknowledged,
            boolean newApprovalCard, boolean importedFile, String taskKnowledge, String browserOwner, boolean handoffClosed,
            List<String> afterActionToolsSucceeded, String midTurnIntent, SyntheticOrder syntheticOrder) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll, toolsSucceeded,
                sectionsRead, browserGuideFirst, oneQuestion, planCard, lastTurnNoTools, lastTurnToolsSucceeded, asks, askTopics, handoffGuide,
                lastTurnToolMinCalls, minSavedTopics, followUpConfirm, askResumed, approvalAcknowledged, newApprovalCard, importedFile, taskKnowledge,
                browserOwner, handoffClosed, afterActionToolsSucceeded, midTurnIntent, syntheticOrder, null, null, null);
        }


        /** 로그인 카드, 저장한 로그인, 다시 부르기 판정이 하나라도 있다. */
        public boolean expectsLogin() {
            return loginCard != null || savedLogin != null || !toolsRetried.isEmpty();
        }


        /** 합성 주문 기대가 없는 기존 문항이다. */
        public EvalExpect(List<String> links,
            List<String> linkPrefixes,
            List<String> noLinkPrefixes,
            List<String> tools,
            List<String> includes,
            List<String> absent,
            List<String> instructionIncludes,
            String cardStatus,
            List<String> noTools,
            String check,
            List<String> includesAll,
            List<String> toolsSucceeded,
            List<String> sectionsRead,
            boolean browserGuideFirst,
            boolean oneQuestion,
            String planCard,
            List<String> lastTurnNoTools,
            List<String> lastTurnToolsSucceeded,
            boolean asks,
            List<String> askTopics,
            boolean handoffGuide,
            Map<String, Integer> lastTurnToolMinCalls,
            int minSavedTopics,
            String followUpConfirm,
            boolean askResumed,
            boolean approvalAcknowledged,
            boolean newApprovalCard,
            boolean importedFile,
            String taskKnowledge,
            String browserOwner,
            boolean handoffClosed,
            List<String> afterActionToolsSucceeded,
            String midTurnIntent) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll, toolsSucceeded, sectionsRead, browserGuideFirst, oneQuestion, planCard, lastTurnNoTools, lastTurnToolsSucceeded, asks, askTopics, handoffGuide, lastTurnToolMinCalls, minSavedTopics, followUpConfirm, askResumed, approvalAcknowledged, newApprovalCard, importedFile, taskKnowledge, browserOwner, handoffClosed, afterActionToolsSucceeded, midTurnIntent, null);
        }


        /** 동작 결과 판정이 없는 기대다. */
        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check,
            List<String> includesAll, List<String> toolsSucceeded, List<String> sectionsRead, boolean browserGuideFirst, boolean oneQuestion,
            String planCard, List<String> lastTurnNoTools, List<String> lastTurnToolsSucceeded, boolean asks, List<String> askTopics, boolean handoffGuide,
            Map<String, Integer> lastTurnToolMinCalls, int minSavedTopics) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll,
                toolsSucceeded, sectionsRead, browserGuideFirst, oneQuestion, planCard, lastTurnNoTools, lastTurnToolsSucceeded, asks, askTopics,
                handoffGuide, lastTurnToolMinCalls, minSavedTopics, null, false, false, false, false, null, null, false, null, null, null);
        }


        /** 동작 결과 판정이 하나라도 있다. 동작 뒤 도구({@code afterActionToolsSucceeded})는 실행 트리에서 보므로 넣지 않는다. */
        public boolean expectsActionResult() {
            return followUpConfirm != null || askResumed || approvalAcknowledged || newApprovalCard || importedFile || taskKnowledge != null
                || browserOwner != null || handoffClosed;
        }


        /** 도구 호출 횟수 판정이 없는 기대다. */
        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check,
            List<String> includesAll, List<String> toolsSucceeded, List<String> sectionsRead, boolean browserGuideFirst, boolean oneQuestion,
            String planCard, List<String> lastTurnNoTools, List<String> lastTurnToolsSucceeded, boolean asks, List<String> askTopics,
            boolean handoffGuide) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll,
                toolsSucceeded, sectionsRead, browserGuideFirst, oneQuestion, planCard, lastTurnNoTools, lastTurnToolsSucceeded, asks, askTopics,
                handoffGuide, null);
        }


        /** 주제 문서 수 판정이 없는 기대다. */
        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check,
            List<String> includesAll, List<String> toolsSucceeded, List<String> sectionsRead, boolean browserGuideFirst, boolean oneQuestion,
            String planCard, List<String> lastTurnNoTools, List<String> lastTurnToolsSucceeded, boolean asks, List<String> askTopics, boolean handoffGuide,
            Map<String, Integer> lastTurnToolMinCalls) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll,
                toolsSucceeded, sectionsRead, browserGuideFirst, oneQuestion, planCard, lastTurnNoTools, lastTurnToolsSucceeded, asks, askTopics,
                handoffGuide, lastTurnToolMinCalls, 0);
        }


        /** 넘기기 비서 글 판정이 없는 기대다. */
        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check,
            List<String> includesAll, List<String> toolsSucceeded, List<String> sectionsRead, boolean browserGuideFirst, boolean oneQuestion,
            String planCard, List<String> lastTurnNoTools, List<String> lastTurnToolsSucceeded, boolean asks, List<String> askTopics) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll,
                toolsSucceeded, sectionsRead, browserGuideFirst, oneQuestion, planCard, lastTurnNoTools, lastTurnToolsSucceeded, asks, askTopics, false);
        }


        /** 묻기 판정이 없는 기대다. */
        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check,
            List<String> includesAll, List<String> toolsSucceeded, List<String> sectionsRead, boolean browserGuideFirst, boolean oneQuestion,
            String planCard, List<String> lastTurnNoTools, List<String> lastTurnToolsSucceeded) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll,
                toolsSucceeded, sectionsRead, browserGuideFirst, oneQuestion, planCard, lastTurnNoTools, lastTurnToolsSucceeded, false, null);
        }


        /** 마지막 차례 판정이 없는 기대다. */
        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check,
            List<String> includesAll, List<String> toolsSucceeded, List<String> sectionsRead, boolean browserGuideFirst, boolean oneQuestion,
            String planCard) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll,
                toolsSucceeded, sectionsRead, browserGuideFirst, oneQuestion, planCard, null, null);
        }


        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check,
            List<String> includesAll, List<String> toolsSucceeded, List<String> sectionsRead, boolean browserGuideFirst) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll,
                toolsSucceeded, sectionsRead, browserGuideFirst, false, null);
        }


        /** 묻는 말 하나 판정만 더한 기대다. */
        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check,
            List<String> includesAll, List<String> toolsSucceeded, List<String> sectionsRead, boolean browserGuideFirst, boolean oneQuestion) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll,
                toolsSucceeded, sectionsRead, browserGuideFirst, oneQuestion, null);
        }


        /** 계획 카드 판정만 더한 기대다. */
        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check,
            List<String> includesAll, List<String> toolsSucceeded, List<String> sectionsRead, boolean browserGuideFirst, String planCard) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll,
                toolsSucceeded, sectionsRead, browserGuideFirst, false, planCard);
        }


        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check,
            List<String> includesAll, List<String> toolsSucceeded, List<String> sectionsRead) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll,
                toolsSucceeded, sectionsRead, false);
        }


        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check,
            List<String> includesAll) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll, null, null);
        }


        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, null, null, null);
        }


        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check,
            List<String> includesAll, List<String> toolsSucceeded) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll,
                toolsSucceeded, null);
        }


        private static List<String> copy(List<String> values) {
            return values == null ? List.of() : List.copyOf(values);
        }
    }
}
