package com.bifos.assistant.quality.application;

import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.quality.screenaction.application.EvalKnowledge;
import com.bifos.assistant.quality.screenaction.application.EvalMemories;
import com.bifos.assistant.quality.expect.domain.FollowUpLeft;
import com.bifos.assistant.quality.expect.domain.KnowledgeLeft;
import com.bifos.assistant.quality.expect.domain.SavedKinds;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.quality.application.dto.JudgedConversation;
import com.bifos.assistant.quality.domain.MidTurnJudgment;
import com.bifos.assistant.quality.expect.domain.AnswerCheck;
import com.bifos.assistant.quality.expect.domain.AnswerLinks;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.quality.expect.domain.ExpectSource;
import com.bifos.assistant.quality.screenaction.application.EvalActions;
import com.bifos.assistant.quality.screenaction.domain.EvalActionObservation;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.quality.application.dto.ScenarioJudgement;

import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.quality.application.AnswerQualityJudge.AnswerMeaning;
import com.bifos.assistant.quality.application.AnswerQualityJudge.LinkState;
import com.bifos.assistant.quality.application.dto.CheckObservation;
import com.bifos.assistant.quality.expect.domain.EvalObservation;
import com.bifos.assistant.quality.domain.ToolObservation;
import com.bifos.assistant.quality.application.dto.TurnObservation;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalResult.AnswerScore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.task.application.TaskService;
import java.util.stream.Collectors;
import java.util.Set;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 묶음 평가 문항이 끝난 뒤 판정에 쓸 값을 모으고 답변 품질 기준의 점수를 낸다. {@link EvalRunner} 가 문항마다 부른다. */
@Component
@RequiredArgsConstructor
class EvalObservations {

    private final DeployCheckObserver observer;
    private final TaskService tasks;
    private final ConnectorActionRepository connectorActions;
    private final EvalCards cards;
    private final EvalKnowledge knowledge;
    private final EvalMemories memories;
    private final EvalActions actions;
    private final EvalLinkOpener linkOpener;
    private final ServiceTimeProperties serviceTime;
    private final SavedLogins savedLogins;
    private final ScenarioMeaningJudge judge;


    /** 마지막 답이 문항의 {@code meaning} 과 같은 뜻인가. 판정 모델이 답하지 못했으면 비어 있다. {@code judgeRuns} 는 판정한 실행의 번호를 받는다. */
    Optional<ScenarioJudgement> meaning(Long runId, CurrentUser evaluation, Agent primary, EvalQuestion question, EvalObservation observation,
        ModelChoice pinned, Consumer<Long> judgeRuns) {
        return judge.matches(runId, evaluation, primary, pinned, question.expect().get(ExpectKeys.MEANING), observation.answer(), judgeRuns);
    }


    /** 답변 품질 문항에서 규칙으로 셀 수 없는 뜻이다. 물을 것이 없으면 모델을 부르지 않는다. 판정 모델이 답하지 못했으면 비어 있다. {@code judgeRuns} 는 판정한 실행의 번호를 받는다. */
    Optional<AnswerMeaning> answerMeaning(Long runId, CurrentUser evaluation, Agent primary, EvalQuestion question, EvalObservation observation,
        ModelChoice pinned, Consumer<Long> judgeRuns) {
        List<String> answers = observation.answers();
        boolean asksPhoto = false;
        if (!answers.isEmpty() && AnswerCheck.PHOTO_REQUEST.equals(AnswerQualityJudge.checkOf(question))
            && !AnswerQualityJudge.drewImage(observation.tools())) {
            Optional<ScenarioJudgement> judged = judge.matches(runId, evaluation, primary, pinned, AnswerQualityJudge.PHOTO_MEANING, String.join("\n\n", answers),
                judgeRuns);
            if (judged.isEmpty()) {
                return Optional.empty();
            }
            asksPhoto = judged.get().match();
        }
        boolean supplement = false;
        if (answers.size() > 1) {
            Optional<ScenarioJudgement> judged = judge.matches(runId, evaluation, primary, pinned,
                AnswerQualityJudge.WHOLE_MEANING + question.turns().getLast().text(), answers.getLast(), judgeRuns);
            if (judged.isEmpty()) {
                return Optional.empty();
            }
            supplement = !judged.get().match();
        }
        return Optional.of(new AnswerMeaning(asksPhoto, supplement));
    }


    /**
     * 답변 품질 기준으로 문항을 판정한다. 답에 든 링크를 열어 본다. 답이 없으면 null 이다. 옛 평가처럼 판정까지 가지 못한 문항이다.
     */
    AnswerScore scoreAnswer(EvalQuestion question, EvalObservation observation, Instant startedAt, AnswerMeaning meaning) {
        if (observation.answers().isEmpty()) {
            return null;
        }
        Map<String, LinkState> links = linkOpener.open(AnswerQualityJudge.sourceLinks(observation.answers()));
        return AnswerQualityJudge.score(AnswerQualityJudge.checkOf(question), observation.answers(), startedAt, links, observation.tools(), serviceTime.zone(),
            meaning);
    }


    /** 기대 항목이 볼 것을 이 대화에서 읽는 창구를 연다. 항목이 부를 때 읽는다. */
    ExpectSource open(JudgedConversation target) {
        return new Source(target);
    }


    /**
     * 답은 마지막으로 글이 있는 답이고, 도구는 문항의 모든 루트 트리에서 끝난 것이다. 끝나지 않은 도구 사건은 빼고 위임 자식 실행의 사건까지 본다. 동작 뒤 도구는 기존 트리에서 이어 간
     * 하위 작업의 호출도 든다.
     */
    private EvalObservation observe(JudgedConversation target) {
        CheckObservation observation = observer.observe(target.user(), target.id(), false);
        List<TurnObservation> turns = observation.turns();
        Long afterActionEvent = target.trail() == null ? null : target.trail().afterActionEvent();
        return new EvalObservation(
            turns.stream().map(TurnObservation::answer).filter(answer -> answer != null && !answer.isBlank()).toList(),
            toolsFrom(turns, target.toolsFrom()),
            toolsFrom(turns, target.lastTurnFrom()),
            afterActionEvent == null ? List.of() : observer.toolsAfter(target.id(), afterActionEvent),
            turns.stream().flatMap(turn -> turn.knowledgeRefs().stream()).toList(),
            turns.stream().flatMap(turn -> turn.guideVerdicts().stream()).toList());
    }


    private static List<ToolObservation> toolsFrom(List<TurnObservation> turns, int from) {
        return turns.stream().skip(from).flatMap(turn -> turn.tools().stream()).toList();
    }


    private List<String> linkedInstructions(CurrentUser user, String answer) {
        List<String> instructions = new ArrayList<>();
        for (String taskId : AnswerLinks.taskIds(answer)) {
            try {
                instructions.add(tasks.get(user, UUID.fromString(taskId)).task().instruction());
            } catch (ApiException | IllegalArgumentException ex) {
                // 링크가 가리키는 작업이 없거나 남의 것이거나, 링크의 번호가 UUID 가 아니다. 지시문 없이 판정한다. 그 밖의 실패는 문항 실패로 올린다.
            }
        }
        return instructions;
    }


    private static String statusName(ConnectorAction card) {
        return card.status() == null ? null : card.status().name();
    }


    /** 여러 항목이 함께 보는 대화와 동작 결과는 한 번만 읽는다. */
    @RequiredArgsConstructor
    private final class Source implements ExpectSource {

        private final JudgedConversation target;
        private EvalObservation conversation;
        private EvalActionObservation acted;


        @Override
        public EvalObservation conversation() {
            if (conversation == null) {
                conversation = observe(target);
            }
            return conversation;
        }


        @Override
        public List<String> instructions() {
            return linkedInstructions(target.user(), conversation().answer());
        }


        @Override
        public String cardStatus() {
            return target.lastCard() == null ? null : connectorActions.findByPublicId(target.lastCard()).map(EvalObservations::statusName).orElse(null);
        }


        @Override
        public long approvalCards() {
            return connectorActions.countByConversationIdAndUserIdAndStatusIsNotNull(target.id(), target.user().id());
        }


        @Override
        public String planCard() {
            return cards.planCard(target.user(), target.id());
        }


        @Override
        public ShownQuestions shownQuestions() {
            return cards.shownQuestions(target.user(), target.id());
        }


        @Override
        public boolean handoffGuide() {
            return cards.handoffGuide(target.user(), target.id());
        }


        @Override
        public long savedTopics() {
            return cards.savedTopicCount(target.user(), target.id());
        }


        /** 마지막 차례의 도구와 같은 경계로 센다. 앞 차례의 저장이 마지막 차례의 저장 실패를 가리지 않는다. */
        @Override
        public long lastTurnSavedTopics() {
            Set<Long> executions = observer.roots(target.id()).stream().skip(target.lastTurnFrom()).map(AgentExecution::id).collect(Collectors.toSet());
            observer.descendants(Set.copyOf(executions)).forEach(child -> executions.add(child.id()));
            return cards.savedTopicCount(target.user(), target.id(), executions);
        }


        @Override
        public KnowledgeLeft knowledgeLeft() {
            return knowledge.left(target.user(), target.id());
        }


        @Override
        public SavedKinds savedKinds() {
            return memories.kinds(target.user(), target.id(), target.trail());
        }


        @Override
        public List<FollowUpLeft> followUpsLeft() {
            return actions.followUpsLeft(target.user(), target.id()).stream()
                .map(row -> new FollowUpLeft(row.title(), row.status(),
                    row.dueAt() == null ? null : LocalDate.ofInstant(row.dueAt(), serviceTime.zone())))
                .toList();
        }


        @Override
        public EvalActionObservation actions() {
            if (acted == null) {
                acted = target.trail() == null ? EvalActionObservation.NONE : actions.observe(target.user(), target.id(), target.publicId(), target.trail());
            }
            return acted;
        }


        @Override
        public List<MidTurnJudgment> midTurnJudgments() {
            return observer.midTurnJudgments(target.id());
        }


        @Override
        public String loginCard() {
            return connectorActions.findFirstByUserIdAndConversationIdAndConnectorIdAndToolNameOrderByIdDesc(
                target.user().id(), target.id(), ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.BROWSER_LOGIN)
                .map(EvalObservations::statusName)
                .orElse(null);
        }


        @Override
        public Boolean reportVerified() {
            return observer.lastReportVerified(target.id());
        }


        /** 값은 풀지 않고 바뀌었는지만 본다. */
        @Override
        public Boolean savedLoginChanged(String site) {
            return savedLogins.changedSince(target.user().id(), site, target.since());
        }
    }
}
