package com.bifos.assistant.quality.expect.application;

import com.bifos.assistant.quality.expect.domain.KnowledgeLeftItem;
import com.bifos.assistant.quality.expect.domain.ToolMaxCallsItem;
import com.bifos.assistant.followup.application.dto.ConfirmCardState;
import com.bifos.assistant.quality.application.dto.EvalVerdict;
import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import com.bifos.assistant.quality.expect.domain.AbsentWordItem;
import com.bifos.assistant.quality.expect.domain.ActionDoneItem;
import com.bifos.assistant.quality.expect.domain.ActionStateItem;
import com.bifos.assistant.quality.expect.domain.AnswerCheckItem;
import com.bifos.assistant.quality.expect.domain.AnyWordItem;
import com.bifos.assistant.quality.expect.domain.AskResumedItem;
import com.bifos.assistant.quality.expect.domain.ApprovalCardsItem;
import com.bifos.assistant.quality.expect.domain.AsksItem;
import com.bifos.assistant.quality.expect.domain.BrowserGuideFirstItem;
import com.bifos.assistant.quality.expect.domain.CardStatusItem;
import com.bifos.assistant.quality.expect.domain.CompletedToolItem;
import com.bifos.assistant.quality.expect.domain.EvalExpect;
import com.bifos.assistant.quality.expect.domain.EveryWordItem;
import com.bifos.assistant.quality.expect.domain.ExpectItem;
import com.bifos.assistant.quality.expect.domain.ExpectKey;
import com.bifos.assistant.quality.expect.domain.ExpectKeys;
import com.bifos.assistant.quality.expect.domain.ExpectProblem;
import com.bifos.assistant.quality.expect.domain.ExpectSource;
import com.bifos.assistant.quality.expect.domain.FollowUpsLeftItem;
import com.bifos.assistant.quality.expect.domain.HandoffGuideItem;
import com.bifos.assistant.quality.expect.domain.InstructionItem;
import com.bifos.assistant.quality.expect.domain.LinkItem;
import com.bifos.assistant.quality.expect.domain.LoginCardItem;
import com.bifos.assistant.quality.expect.domain.MeaningItem;
import com.bifos.assistant.quality.expect.domain.MidTurnIntentItem;
import com.bifos.assistant.quality.expect.domain.NoFailedToolItem;
import com.bifos.assistant.quality.expect.domain.PlanCardItem;
import com.bifos.assistant.quality.expect.domain.ReportVerifiedItem;
import com.bifos.assistant.quality.expect.domain.RetriedToolItem;
import com.bifos.assistant.quality.expect.domain.SavedKindsItem;
import com.bifos.assistant.quality.expect.domain.SavedLoginItem;
import com.bifos.assistant.quality.expect.domain.SavedTopicsItem;
import com.bifos.assistant.quality.expect.domain.SectionsReadItem;
import com.bifos.assistant.quality.expect.domain.SucceededToolItem;
import com.bifos.assistant.quality.expect.domain.SyntheticOrderItem;
import com.bifos.assistant.quality.expect.domain.SyntheticWriteItem;
import com.bifos.assistant.quality.expect.domain.ToolMinCallsItem;
import com.bifos.assistant.quality.screenaction.application.EvalActionChecks;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** 기대 항목의 목록이다. 묶음 읽기, 실행기, 본인 대화 판정이 문항에 적은 항목만 이 순서로 돌린다. */
@Component
public class ExpectItems {

    /** 미달을 적는 순서다. */
    private final List<ExpectItem<?>> items = List.of(
        LinkItem.exact(), LinkItem.prefix(), LinkItem.noPrefix(),
        CompletedToolItem.used(), SucceededToolItem.anywhere(), SucceededToolItem.inLastTurn(), SucceededToolItem.afterAction(), new ToolMinCallsItem(), new ToolMaxCallsItem(),
        new SectionsReadItem(), new BrowserGuideFirstItem(), CompletedToolItem.unused(), new NoFailedToolItem(), CompletedToolItem.unusedInLastTurn(),
        SavedTopicsItem.anywhere(), SavedTopicsItem.inLastTurn(), new KnowledgeLeftItem(), new SavedKindsItem(), new FollowUpsLeftItem(),
        new AnyWordItem(), new EveryWordItem(), new AbsentWordItem(), InstructionItem.includes(), InstructionItem.absent(), new AsksItem(),
        new CardStatusItem(), new ApprovalCardsItem(), new PlanCardItem(), new HandoffGuideItem(),
        ActionStateItem.followUpConfirm(names(ConfirmCardState.values())), new AskResumedItem(), ActionDoneItem.approvalAcknowledged(),
        ActionDoneItem.newApprovalCard(), ActionDoneItem.importedFile(),
        ActionStateItem.taskKnowledge(Set.of(EvalActionChecks.ARCHIVED)),
        ActionDoneItem.handoffClosed(),
        new MidTurnIntentItem(), new LoginCardItem(), new ReportVerifiedItem(), new SavedLoginItem(), new RetriedToolItem(),
        new SyntheticOrderItem(), new SyntheticWriteItem(), new AnswerCheckItem(), new MeaningItem());


    /** 항목이 없는 칸을 묶음에 적으면 판정 없이 통과하고, 한 칸을 둘이 맡으면 두 번 판정한다. 그런 목록으로는 뜨지 않는다. */
    public ExpectItems() {
        List<String> covered = items.stream().map(item -> item.key().name()).sorted().toList();
        if (!covered.equals(ExpectKeys.names().stream().sorted().toList())) {
            throw new IllegalStateException("expect keys and items differ: " + covered);
        }
    }


    /** 문항의 기대가 틀렸으면 그 칸과 까닭이고, 맞으면 null 이다. */
    public ExpectProblem problem(EvalQuestion question, PassRule pass) {
        EvalExpect expect = question.expect();
        for (ExpectItem<?> item : written(expect)) {
            String problem = problem(item, question, pass);
            if (problem != null) {
                return new ExpectProblem(item.key().name(), problem);
            }
        }
        // 기대가 없으면 무엇을 답해도 통과한다
        return pass.answerQuality() || written(expect).stream().anyMatch(ExpectItem::enough) ? null : new ExpectProblem(null, "has no expectation");
    }


    /** 고른 칸의 값만 보고 알 수 있는 틀린 점이다. 없으면 null 이다. 문항 없이 기대만 받는 본인 대화 판정이 쓴다. */
    public String problem(EvalExpect expect, Set<ExpectKey<?>> keys) {
        for (ExpectItem<?> item : written(expect)) {
            String problem = keys.contains(item.key()) ? problem(item, expect) : null;
            if (problem != null) {
                return problem;
            }
        }
        return null;
    }


    /** 적은 항목마다 대화에서 볼 것을 읽어 판정하고 어긋난 것을 모은다. */
    public EvalVerdict judge(EvalExpect expect, ExpectSource source) {
        List<String> failures = new ArrayList<>();
        boolean passed = true;
        for (ExpectItem<?> item : written(expect)) {
            List<String> misses = misses(item, expect, source);
            passed &= misses.stream().noneMatch(item::fails);
            failures.addAll(misses);
        }
        return new EvalVerdict(passed, failures);
    }


    /** 맡긴 일이 열린 채로 판정하는 항목을 적었는가. */
    public boolean judgedWhileOpen(EvalExpect expect) {
        return written(expect).stream().anyMatch(ExpectItem::judgedWhileOpen);
    }


    /** 맡긴 일이 열린 채로 판정하는 항목 가운데 채워진 것이 있는가. 있으면 맡긴 일이 끝나기를 더 기다리지 않는다. */
    public boolean readyWhileOpen(EvalExpect expect, ExpectSource source) {
        return written(expect).stream().filter(ExpectItem::judgedWhileOpen).anyMatch(item -> misses(item, expect, source).isEmpty());
    }


    private List<ExpectItem<?>> written(EvalExpect expect) {
        Predicate<ExpectItem<?>> written = item -> expect.has(item.key());
        return items.stream().filter(written).toList();
    }


    private static <T> String problem(ExpectItem<T> item, EvalQuestion question, PassRule pass) {
        String problem = problem(item, question.expect());
        return problem == null ? item.misplaced(question.expect().get(item.key()), question, pass) : problem;
    }


    private static <T> String problem(ExpectItem<T> item, EvalExpect expect) {
        return item.problem(expect.get(item.key()));
    }


    private static <T> List<String> misses(ExpectItem<T> item, EvalExpect expect, ExpectSource source) {
        return item.misses(expect.get(item.key()), source);
    }


    private static Set<String> names(Enum<?>... values) {
        return Arrays.stream(values).map(Enum::name).collect(Collectors.toUnmodifiableSet());
    }
}
