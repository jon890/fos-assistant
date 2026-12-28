package com.bifos.assistant.quality.domain;

import com.bifos.assistant.quality.expect.domain.EvalExpect;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Dates;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Place;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Tone;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.quality.domain.type.ActionTiming;
import com.bifos.assistant.quality.domain.type.CardAction;
import com.bifos.assistant.quality.domain.type.EvalActionType;
import com.bifos.assistant.quality.domain.type.PlanAction;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 평가 묶음 하나다(docs/features/admin/agent-quality/design.md 의 「묶음 파일」). 새 묶음은 파일을 더해 만들고 실행기를 고치지 않는다.
 *
 * @param id 묶음 id. 파일 이름과 같다
 * @param title 화면에 보일 이름
 * @param timeoutMinutes 문항 하나의 상한(분). 없으면 10, 가장 길게 120
 * @param pass 묶음 통과 규칙. 없으면 통과 문항 비율 0.85
 */
public record EvalBundle(String id, String title, Integer timeoutMinutes, PassRule pass, List<EvalQuestion> questions) {


    public static final int DEFAULT_TIMEOUT_MINUTES = 10;
    /** 멈춘 문항 하나가 평가를 오래 붙들지 않게 하는 상한이다. */
    public static final int MAX_TIMEOUT_MINUTES = 120;
    public static final double DEFAULT_RATIO = 0.85;

    public EvalBundle {
        timeoutMinutes = timeoutMinutes == null ? DEFAULT_TIMEOUT_MINUTES : timeoutMinutes;
        pass = pass == null ? new PassRule(PassRule.RATIO, DEFAULT_RATIO) : pass;
        questions = questions == null ? List.of() : List.copyOf(questions);
    }


    public EvalBundle withQuestions(List<EvalQuestion> read) {
        return new EvalBundle(id, title, timeoutMinutes, pass, read);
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
     * @param definitionVersion 평가 DB 에서 읽은 글의 버전. 결과에 함께 적는다. DB 에서 읽지 않았으면 null
     */
    public record EvalQuestion(
        String id, String tag, List<EvalTurn> turns, EvalExpect expect, boolean keepConversation, EvalRequires requires, String primaryName,
        EvalSetup setup, Integer definitionVersion) {

        public EvalQuestion {
            turns = turns == null ? List.of() : List.copyOf(turns);
            expect = expect == null ? EvalExpect.NONE : expect;
            setup = setup == null ? EvalSetup.NONE : setup;
        }


        public EvalQuestion(
            String id, String tag, List<EvalTurn> turns, EvalExpect expect, boolean keepConversation, EvalRequires requires, String primaryName,
            EvalSetup setup) {
            this(id, tag, turns, expect, keepConversation, requires, primaryName, setup, null);
        }


        public EvalQuestion withDefinitionVersion(Integer version) {
            return new EvalQuestion(id, tag, turns, expect, keepConversation, requires, primaryName, setup, version);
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


        /** 이 종류의 동작을 하는 차례가 있는가. */
        public boolean has(EvalActionType type) {
            return turns.stream().anyMatch(turn -> turn.has(type));
        }
    }

    /**
     * 문항 차례 앞에 실행기가 정하는 평가 사용자의 상태다(docs/features/admin/agent-quality/design.md 의 「묶음 파일」).
     *
     * @param userProfile 사용자 프로필의 준비. 없으면 켜진 빈 프로필로 돈다
     * @param syntheticStore 합성 판매처나 모의 응모 사이트의 이름. 합성 주문이나 합성 쓰기 기대와 함께 적는다
     * @param taskKnowledge 문항 앞에 만들 개인 요령. 만든 것은 문항 끝에 지운다. 없으면 빈 목록이다
     * @param memories 문항 앞에 만들 기억. 만든 것은 문항 끝에 지운다. 없으면 빈 목록이다
     * @param followUps 문항 앞에 첫 대화에 만들 닫힌 할 일. 만든 것은 문항 끝에 지운다. 없으면 빈 목록이다
     */
    public record EvalSetup(EvalProfileSetup userProfile, List<EvalTaskKnowledgeSetup> taskKnowledge, String syntheticStore,
        List<EvalMemorySetup> memories, List<EvalFollowUpSetup> followUps) {

        public EvalSetup(EvalProfileSetup userProfile, List<EvalTaskKnowledgeSetup> taskKnowledge, String syntheticStore, List<EvalMemorySetup> memories) {
            this(userProfile, taskKnowledge, syntheticStore, memories, null);
        }


        public EvalSetup(EvalProfileSetup userProfile, List<EvalTaskKnowledgeSetup> taskKnowledge) {
            this(userProfile, taskKnowledge, null, null);
        }


        public static final EvalSetup NONE = new EvalSetup(null, null);


        public EvalSetup {
            taskKnowledge = taskKnowledge == null ? List.of() : List.copyOf(taskKnowledge);
            memories = memories == null ? List.of() : List.copyOf(memories);
            followUps = followUps == null ? List.of() : List.copyOf(followUps);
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

    /** 맡긴 일의 질문 대기를 허용한다. 카드의 답과 권장, 답한 뒤 새 기억을 남기지 않았는지를 확인할 수 있다. */
    public record EvalAsk(String answer, String recommended, String reasonIncludes, boolean noMemory) {
    }
}
