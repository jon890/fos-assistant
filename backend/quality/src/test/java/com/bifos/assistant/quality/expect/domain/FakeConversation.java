package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.MidTurnJudgment;
import com.bifos.assistant.quality.domain.ToolObservation;
import com.bifos.assistant.quality.screenaction.domain.EvalActionObservation;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import lombok.Setter;
import lombok.experimental.Accessors;
import lombok.experimental.Tolerate;

/** 기대 항목이 볼 것을 테스트가 정해 둔 대화다. 정하지 않은 것은 그 대화에 없는 것이다. */
@Setter
@Accessors(fluent = true, chain = true)
public class FakeConversation implements ExpectSource {

    private final String answer;
    private List<ToolObservation> tools = List.of();
    /** 정하지 않으면 대화 전체의 도구와 같다. */
    private List<ToolObservation> lastTurnTools;
    private List<ToolObservation> afterActionTools = List.of();
    private List<String> knowledgeRefs = List.of();
    private List<String> guideVerdicts = List.of();
    private List<String> instructions = List.of();
    private String cardStatus;
    private long approvalCards;
    private String planCard = "none";
    private List<String> planQuestions = List.of();
    private List<String> cardQuestions = List.of();
    private boolean handoffGuide;
    private long savedTopics;
    private long lastTurnSavedTopics;
    private KnowledgeLeft knowledgeLeft = new KnowledgeLeft(List.of(), 0);
    private SavedKinds savedKinds = new SavedKinds(List.of(), List.of());
    private List<FollowUpLeft> followUpsLeft = List.of();
    private EvalActionObservation actions = EvalActionObservation.NONE;
    private List<MidTurnJudgment> midTurnJudgments = List.of();
    private String loginCard;
    private Boolean reportVerified;
    /** 값이 바뀐 사이트다. */
    private Set<String> changedLogins = Set.of();


    public FakeConversation(String answer) {
        this.answer = answer;
    }


    /** 이 이름의 도구를 한 번씩 성공했다. */
    public FakeConversation called(String... names) {
        return tools(Arrays.stream(names).map(FakeConversation::ok).toList());
    }


    /** Control Plane 도구의 성공한 호출이다. */
    public static ToolObservation ok(String name) {
        return new ToolObservation("mcp__fos_assistant__" + name, false);
    }


    /** Control Plane 도구의 실패한 호출이다. */
    public static ToolObservation failed(String name) {
        return new ToolObservation("mcp__fos_assistant__" + name, true);
    }


    @Override
    public EvalObservation conversation() {
        return new EvalObservation(List.of(answer), tools, lastTurnTools == null ? tools : lastTurnTools, afterActionTools, knowledgeRefs, guideVerdicts);
    }


    @Override
    public ShownQuestions shownQuestions() {
        return new ShownQuestions(planQuestions, cardQuestions);
    }


    @Override
    public Boolean savedLoginChanged(String site) {
        return changedLogins.contains(site);
    }


    @Override
    @Tolerate
    public List<String> instructions() {
        return instructions;
    }


    @Override
    @Tolerate
    public String cardStatus() {
        return cardStatus;
    }


    @Override
    @Tolerate
    public long approvalCards() {
        return approvalCards;
    }


    @Override
    @Tolerate
    public String planCard() {
        return planCard;
    }


    @Override
    @Tolerate
    public boolean handoffGuide() {
        return handoffGuide;
    }


    @Override
    @Tolerate
    public KnowledgeLeft knowledgeLeft() {
        return knowledgeLeft;
    }


    @Override
    @Tolerate
    public SavedKinds savedKinds() {
        return savedKinds;
    }


    @Override
    @Tolerate
    public List<FollowUpLeft> followUpsLeft() {
        return followUpsLeft;
    }


    @Override
    @Tolerate
    public long savedTopics() {
        return savedTopics;
    }


    @Override
    @Tolerate
    public long lastTurnSavedTopics() {
        return lastTurnSavedTopics;
    }


    @Override
    @Tolerate
    public EvalActionObservation actions() {
        return actions;
    }


    @Override
    @Tolerate
    public List<MidTurnJudgment> midTurnJudgments() {
        return midTurnJudgments;
    }


    @Override
    @Tolerate
    public String loginCard() {
        return loginCard;
    }


    @Override
    @Tolerate
    public Boolean reportVerified() {
        return reportVerified;
    }
}
