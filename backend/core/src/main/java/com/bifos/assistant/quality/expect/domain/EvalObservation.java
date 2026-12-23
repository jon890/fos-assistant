package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.MidTurnJudgment;
import com.bifos.assistant.quality.domain.ToolObservation;
import com.bifos.assistant.quality.screenaction.domain.EvalActionObservation;
import java.util.List;
import java.util.Set;

/**
 * 평가 문항 하나가 끝난 뒤 판정에 쓰는 값이다. 실행기가 평가 대화에서 모으고 {@code EvalJudge} 는 이 값만 본다.
 *
 * @param answer 마지막 답 글. 답이 없으면 빈 글
 * @param completedTools 실행 트리 전체에서 끝난 Hermes 내장 도구와 Control Plane 도구의 이름. Control Plane 도구 앞의 {@code mcp__fos_assistant__} 는 뗀다
 * @param instructions 답이 링크한 예약 작업들의 지시문
 * @param cardStatus 마지막으로 누른 승인 줄의 상태. 누른 줄이 없으면 null
 * @param answers 글이 있는 답 모두. 루트 실행 차례이고 위임 결과를 전하는 자동 turn 의 답도 든다. 답변 품질 판정이 본다
 * @param tools 실행 트리 전체의 끝난 도구 사건. 이름은 Hermes 쪽 이름 그대로다
 * @param knowledgeRefs 읽은 작업 지식의 참조({@code playbook:<사이트>#<절>}). 절 목록은 본문을 읽은 참조에서 뺀다
 * @param guideVerdicts 문항의 모든 트리에서 화면 도구를 쓴 실행마다의 브라우저 공통 요령 판정 이름
 * @param planCard 계획 카드의 모양({@code questions}, {@code noQuestions}, {@code folded}, {@code none}, 시작한 일 카드가 있으면 뒤에
 * {@code +started}). 모으지 않았으면 null
 * @param lastTurnTools 마지막 차례(사용자가 마지막으로 보낸 글)부터 연 실행 트리의 끝난 도구 사건. 모으지 않았으면 {@code tools} 와 같다
 * @param cardQuestions 맡긴 일의 열린 질문 카드에 보이는 묻는 말. 답 글 밖에서 사용자에게 물은 것이다
 * @param planQuestions 시작 전 계획 카드의 조건 질문 이름. 무언가를 물었는지는 세고, 프로필 칸을 물었는지는 세지 않는다
 * @param handoffGuide 문항의 대화에 비서 글이 적힌 열린 로그인 넘기기가 있는가
 * @param actions 차례 동작 뒤의 상태. 모으지 않았으면 {@link EvalActionObservation#NONE}
 * @param afterActionTools 마지막 차례 동작 뒤에 연 실행 트리의 끝난 도구 사건. 동작이 없었거나 모으지 않았으면 비어 있다
 * @param midTurnJudgments 답 중에 보낸 글의 판단 기록. 만든 순서다. 모으지 않았으면 빈 목록
 * @param login 로그인 카드와 저장한 로그인의 관찰. 모으지 않았으면 {@link LoginObservation#NONE}
 */
public record EvalObservation(
    String answer,
    Set<String> completedTools,
    List<String> instructions,
    String cardStatus,
    List<String> answers,
    List<ToolObservation> tools,
    List<String> knowledgeRefs,
    List<String> guideVerdicts,
    String planCard,
    List<ToolObservation> lastTurnTools,
    List<String> cardQuestions,
    List<String> planQuestions,
    boolean handoffGuide,
    EvalActionObservation actions,
    List<ToolObservation> afterActionTools,
    List<MidTurnJudgment> midTurnJudgments,
    LoginObservation login) {

    /**
     * 로그인 판정에 쓰는 값이다.
     *
     * @param loginCard 그 대화의 마지막 로그인 카드 상태 이름. 카드가 없으면 null
     * @param savedLoginChanged 문항이 시작된 뒤 기대한 사이트의 저장한 로그인이 저장, 교체, 삭제됐는가. 보지 않았으면 null
     */
    public record LoginObservation(String loginCard, Boolean savedLoginChanged) {
        public static final LoginObservation NONE = new LoginObservation(null, null);
    }


    public EvalObservation {
        answer = answer == null ? "" : answer;
        completedTools = completedTools == null ? Set.of() : Set.copyOf(completedTools);
        instructions = instructions == null ? List.of() : List.copyOf(instructions);
        answers = answers == null ? List.of() : List.copyOf(answers);
        tools = tools == null ? List.of() : List.copyOf(tools);
        lastTurnTools = lastTurnTools == null ? tools : List.copyOf(lastTurnTools);
        knowledgeRefs = knowledgeRefs == null ? List.of() : List.copyOf(knowledgeRefs);
        guideVerdicts = guideVerdicts == null ? List.of() : List.copyOf(guideVerdicts);
        cardQuestions = cardQuestions == null ? List.of() : List.copyOf(cardQuestions);
        planQuestions = planQuestions == null ? List.of() : List.copyOf(planQuestions);
        actions = actions == null ? EvalActionObservation.NONE : actions;
        afterActionTools = afterActionTools == null ? List.of() : List.copyOf(afterActionTools);
        midTurnJudgments = midTurnJudgments == null ? List.of() : List.copyOf(midTurnJudgments);
        login = login == null ? LoginObservation.NONE : login;
    }


    /** 로그인을 보지 않은 관찰이다. */
    public EvalObservation(String answer, Set<String> completedTools, List<String> instructions, String cardStatus, List<String> answers,
        List<ToolObservation> tools, List<String> knowledgeRefs, List<String> guideVerdicts, String planCard, List<ToolObservation> lastTurnTools,
        List<String> cardQuestions, List<String> planQuestions, boolean handoffGuide, EvalActionObservation actions, List<ToolObservation> afterActionTools,
        List<MidTurnJudgment> midTurnJudgments) {
        this(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, planCard, lastTurnTools, cardQuestions,
            planQuestions, handoffGuide, actions, afterActionTools, midTurnJudgments, null);
    }


    /** 로그인 관찰을 더한 값이다. */
    public EvalObservation withLogin(LoginObservation observed) {
        return new EvalObservation(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, planCard, lastTurnTools,
            cardQuestions, planQuestions, handoffGuide, actions, afterActionTools, midTurnJudgments, observed);
    }


    /** 답 중 글 판단 기록을 보지 않은 관찰이다. */
    public EvalObservation(String answer, Set<String> completedTools, List<String> instructions, String cardStatus, List<String> answers,
        List<ToolObservation> tools, List<String> knowledgeRefs, List<String> guideVerdicts, String planCard, List<ToolObservation> lastTurnTools,
        List<String> cardQuestions, List<String> planQuestions, boolean handoffGuide, EvalActionObservation actions, List<ToolObservation> afterActionTools) {
        this(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, planCard, lastTurnTools, cardQuestions,
            planQuestions, handoffGuide, actions, afterActionTools, null);
    }


    /** 동작 뒤 상태를 보지 않은 관찰이다. */
    public EvalObservation(String answer, Set<String> completedTools, List<String> instructions, String cardStatus, List<String> answers,
        List<ToolObservation> tools, List<String> knowledgeRefs, List<String> guideVerdicts, String planCard, List<ToolObservation> lastTurnTools,
        List<String> cardQuestions, List<String> planQuestions, boolean handoffGuide) {
        this(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, planCard, lastTurnTools, cardQuestions,
            planQuestions, handoffGuide, null, null);
    }


    /** 넘기기 비서 글을 보지 않은 관찰이다. */
    public EvalObservation(String answer, Set<String> completedTools, List<String> instructions, String cardStatus, List<String> answers,
        List<ToolObservation> tools, List<String> knowledgeRefs, List<String> guideVerdicts, String planCard, List<ToolObservation> lastTurnTools,
        List<String> cardQuestions, List<String> planQuestions) {
        this(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, planCard, lastTurnTools, cardQuestions,
            planQuestions, false);
    }


    /** 넘기기 비서 글 관찰을 더한 값이다. */
    public EvalObservation withHandoffGuide(boolean found) {
        return new EvalObservation(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, planCard, lastTurnTools,
            cardQuestions, planQuestions, found, actions, afterActionTools, midTurnJudgments, login);
    }


    /** 답 중 글 판단 기록을 더한 값이다. */
    public EvalObservation withMidTurnJudgments(List<MidTurnJudgment> judged) {
        return new EvalObservation(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, planCard, lastTurnTools,
            cardQuestions, planQuestions, handoffGuide, actions, afterActionTools, judged, login);
    }


    /** 차례 동작 뒤 상태를 더한 값이다. */
    public EvalObservation withActions(EvalActionObservation observed) {
        return new EvalObservation(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, planCard, lastTurnTools,
            cardQuestions, planQuestions, handoffGuide, observed, afterActionTools, midTurnJudgments, login);
    }


    /** 마지막 차례 동작 뒤에 연 실행 트리의 도구를 더한 값이다. */
    public EvalObservation withAfterActionTools(List<ToolObservation> observed) {
        return new EvalObservation(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, planCard, lastTurnTools,
            cardQuestions, planQuestions, handoffGuide, actions, observed, midTurnJudgments, login);
    }


    /** 계획 조건 질문이 없는 관찰이다. 질문 카드 질문만 넘긴다. */
    public EvalObservation(String answer, Set<String> completedTools, List<String> instructions, String cardStatus, List<String> answers,
        List<ToolObservation> tools, List<String> knowledgeRefs, List<String> guideVerdicts, String planCard, List<ToolObservation> lastTurnTools,
        List<String> cardQuestions) {
        this(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, planCard, lastTurnTools, cardQuestions, null);
    }


    /** 질문 카드와 시작 전 계획의 조건 질문을 한 번에 넘긴다. */
    public EvalObservation(String answer, Set<String> completedTools, List<String> instructions, String cardStatus, List<String> answers,
        List<ToolObservation> tools, List<String> knowledgeRefs, List<String> guideVerdicts, String planCard, List<ToolObservation> lastTurnTools,
        ShownQuestions shown) {
        this(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, planCard, lastTurnTools,
            shown == null ? null : shown.cardQuestions(), shown == null ? null : shown.planQuestions());
    }


    public EvalObservation(String answer, Set<String> completedTools, List<String> instructions, String cardStatus, List<String> answers,
        List<ToolObservation> tools, List<String> knowledgeRefs, List<String> guideVerdicts, String planCard, List<ToolObservation> lastTurnTools) {
        this(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, planCard, lastTurnTools, null, null);
    }


    public EvalObservation(String answer, Set<String> completedTools, List<String> instructions, String cardStatus, List<String> answers,
        List<ToolObservation> tools, List<String> knowledgeRefs, List<String> guideVerdicts, String planCard) {
        this(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, planCard, null);
    }


    public EvalObservation(String answer, Set<String> completedTools, List<String> instructions, String cardStatus, List<String> answers,
        List<ToolObservation> tools, List<String> knowledgeRefs, List<String> guideVerdicts) {
        this(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, guideVerdicts, null);
    }


    public EvalObservation(String answer, Set<String> completedTools, List<String> instructions, String cardStatus, List<String> answers,
        List<ToolObservation> tools, List<String> knowledgeRefs) {
        this(answer, completedTools, instructions, cardStatus, answers, tools, knowledgeRefs, null);
    }


    public EvalObservation(String answer, Set<String> completedTools, List<String> instructions, String cardStatus, List<String> answers,
        List<ToolObservation> tools) {
        this(answer, completedTools, instructions, cardStatus, answers, tools, null, null);
    }


    public EvalObservation(String answer, Set<String> completedTools, List<String> instructions, String cardStatus) {
        this(answer, completedTools, instructions, cardStatus, null, null, null, null);
    }


    /** 답 글 밖에서 보인 질문이다. {@code planQuestions} 는 시작 전 계획의 조건이고 {@code cardQuestions} 는 질문 카드다. */
    public record ShownQuestions(List<String> planQuestions, List<String> cardQuestions) {
    }
}
