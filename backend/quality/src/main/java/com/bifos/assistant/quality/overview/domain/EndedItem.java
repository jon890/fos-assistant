package com.bifos.assistant.quality.overview.domain;

import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.EvalResult.ServedModel;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalCause;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import java.time.Instant;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** 끝난 문항 결과 하나와 그 문항을 돌린 평가다. 까닭의 나눔과 규칙 이름을 한 곳에서 읽는다. */
public record EndedItem(QualityRun run, EvalResult eval, ItemResult item) {


    private static final String RULES = "RULES";
    private static final Pattern NAMED_RULE = Pattern.compile("([A-Z][A-Z0-9_]*)(?::.*)?", Pattern.DOTALL);

    /** 평가의 끝난 문항이다. 도는 문항은 뺀다. */
    public static Stream<EndedItem> of(QualityRun run) {
        EvalResult eval = run.evalResult();
        return eval.items().stream()
            .filter(item -> item.status() != EvalItemStatus.RUNNING)
            .map(item -> new EndedItem(run, eval, item));
    }


    /** 돈 문항인가. 건너뛴 문항만 아니다. */
    public boolean ran() {
        return item.status() != EvalItemStatus.SKIPPED;
    }


    /** 비서에게 보내 걸린 시간을 잰 문항인가. 평가가 멈춰 보내지 못한 문항은 시작 시각이 없고, 도는 중에 끊긴 문항은 걸린 시간이 0 으로 남는다. */
    public boolean sent() {
        return ran() && item.startedAt() != null && item.elapsedMs() > 0;
    }


    public boolean passed() {
        return item.status() == EvalItemStatus.PASSED;
    }


    public boolean notPassed() {
        return ran() && !passed();
    }


    /** 통과하지 못한 까닭의 나눔이다. 통과했거나 건너뛰었으면 null 이다. */
    public EvalCause cause() {
        return notPassed() ? EvalCause.of(item.reasonCode(), !item.failures().isEmpty()) : null;
    }


    /** 처음 어긴 규칙의 이름이다. 규칙 미달이 아니거나 처음 까닭이 {@code 이름} 이나 {@code 이름:대상} 꼴이 아니라 문장이면 null 이다. */
    public String rule() {
        if (!RULES.equals(item.reasonCode()) || item.failures().isEmpty()) {
            return null;
        }
        Matcher named = NAMED_RULE.matcher(item.failures().getFirst());
        return named.matches() ? named.group(1) : null;
    }


    public Instant startedAt() {
        return item.startedAt() == null ? run.startedAt() : item.startedAt();
    }


    /** 정한 모델이나 단계다. */
    public Planned planned() {
        return Planned.of(eval);
    }


    public List<ServedModel> served() {
        return item.usage() == null ? List.of() : item.usage().served();
    }


    /** 정한 모델과 다른 모델이 답했는가. 단계로 돈 평가는 정한 모델이 없어 거짓이다. */
    public boolean mismatched() {
        return eval.model() != null && eval.model().differsFrom(served());
    }


    public QuestionKey key() {
        return QuestionKey.of(item);
    }


    /** 묶음 안의 문항 하나다. 문항 식별자는 묶음 안에서만 하나다. */
    public record QuestionKey(String bundle, String question) {

        public static QuestionKey of(ItemResult item) {
            return new QuestionKey(item.bundle(), item.question());
        }
    }

    /** 평가가 정한 모델이다. 모델을 고정했으면 단계를 보지 않는다. */
    public record Planned(String tier, PinnedModel model) {

        public static Planned of(EvalResult eval) {
            return new Planned(eval.model() == null ? eval.tier() : null, eval.model());
        }
    }
}
