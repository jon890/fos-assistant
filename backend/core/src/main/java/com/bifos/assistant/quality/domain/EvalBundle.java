package com.bifos.assistant.quality.domain;

import com.bifos.assistant.quality.domain.type.CardAction;
import com.bifos.assistant.quality.domain.type.PlanAction;
import java.util.List;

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
     */
    public record EvalQuestion(
        String id, String tag, List<EvalTurn> turns, EvalExpect expect, boolean keepConversation, EvalRequires requires, String primaryName) {

        public EvalQuestion {
            turns = turns == null ? List.of() : List.copyOf(turns);
            expect = expect == null ? EvalExpect.NONE : expect;
        }


        public EvalQuestion(String id, String tag, List<EvalTurn> turns, EvalExpect expect, boolean keepConversation, EvalRequires requires) {
            this(id, tag, turns, expect, keepConversation, requires, null);
        }


        public EvalQuestion(String id, String tag, List<EvalTurn> turns, EvalExpect expect, boolean keepConversation) {
            this(id, tag, turns, expect, keepConversation, null, null);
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
     * 건너뜀이다(mid-turn-message 설계 「품질 묶음」)
     */
    public record EvalTurn(
        String text, String attachment, CardAction card, boolean newConversation, Integer replyTo, EvalAsk delegatedAsk, boolean scheduled,
        boolean afterAnswer, PlanAction plan) {

        public EvalTurn {
            plan = plan == null ? PlanAction.START : plan;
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
     * @param toolsSucceeded 실패하지 않고 끝난 호출이 하나 이상 있어야 하는 도구. {@code tools} 는 실패한 호출도 끝난 것으로 세므로, 도구가
     * 실제로 성공해 내용을 돌려줬는지 봐야 하는 문항이 쓴다. 비워 두면 보지 않는다
     * @param sectionsRead 작업 지식에서 본문을 읽은 기록이 있어야 하는 절의 참조({@code playbook:<사이트>#<절>}). 절 목록만 읽거나 다른 사이트의 절을
     * 읽은 실행은 통과하지 못한다. 비워 두면 보지 않는다
     * @param browserGuideFirst 참이면 화면 도구를 쓴 실행마다 첫 화면 도구 호출 전에 브라우저 공통 요령을 읽어야 한다. 화면 도구를 쓴 실행이 없어도 실패다
     * ({@code docs/features/browser/browser-playbook/design.md} 의 「품질 묶음」)
     * @param planCard 시작하지 않은 계획 카드의 모양. {@code questions} 는 조건 질문이 있는 계획 카드, {@code noQuestions} 는 계획 카드가 있고 모두
     * 조건 질문이 없음, {@code planned} 는 조건 질문과 상관없이 시작 전 계획 카드가 있음이다. 이 셋은 시작한 일 카드가 없어야 하고 접힌 계획은 세지 않는다.
     * {@code none} 은 계획 카드가 없음이다. 차례의 {@code plan} 을 {@code leave} 로 둔 문항이 쓴다
     * ({@code docs/features/agent/plan-preview/design.md} 의 「품질 평가」). 비워 두면 보지 않는다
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
        String planCard) {


        /** 계획 카드 판정 값이다 */
        public static final List<String> PLAN_CARDS = List.of("questions", "noQuestions", "planned", "none");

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
        }


        public EvalExpect(List<String> links, List<String> linkPrefixes, List<String> noLinkPrefixes, List<String> tools, List<String> includes,
            List<String> absent, List<String> instructionIncludes, String cardStatus, List<String> noTools, String check,
            List<String> includesAll, List<String> toolsSucceeded, List<String> sectionsRead, boolean browserGuideFirst) {
            this(links, linkPrefixes, noLinkPrefixes, tools, includes, absent, instructionIncludes, cardStatus, noTools, check, includesAll,
                toolsSucceeded, sectionsRead, browserGuideFirst, null);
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
