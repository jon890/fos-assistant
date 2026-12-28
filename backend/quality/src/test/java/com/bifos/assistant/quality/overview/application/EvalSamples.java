package com.bifos.assistant.quality.overview.application;

import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemUsage;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.EvalResult.ServedModel;
import com.bifos.assistant.quality.domain.EvalResult.TurnTrace;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.EvalRunSource;
import com.bifos.assistant.quality.domain.type.EvalTurnState;
import com.bifos.assistant.quality.domain.type.EvalTurnStep;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.test.util.ReflectionTestUtils;

/** 평가를 모아 세는 검사가 함께 쓰는 평가 줄과 문항 결과다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class EvalSamples {

    static final Instant NOW = Instant.parse("2026-12-20T00:00:00Z");
    static final CurrentUser ADMIN = new CurrentUser(2L, "admin@example.com", "관리자", 10L, UserRole.ADMIN);
    static final PinnedModel MODEL_A = new PinnedModel("provider-a", "model-a", null);
    static final PinnedModel MODEL_B = new PinnedModel("provider-b", "model-b", null);


    /** 모델을 고정했으면 단계는 비운다. 번호가 크면 나중에 시작한 평가다. */
    static QualityRun run(long id, int daysAgo, String tier, PinnedModel model, ItemResult... items) {
        EvalResult result = new EvalResult(tier, List.of(), List.of(items), true, null, model);
        QualityRun run = QualityRun.startEval(ADMIN.groupId(), QualityRunTrigger.ADMIN, items.length, result,
            NOW.minusSeconds(daysAgo * 86_400L));
        ReflectionTestUtils.setField(run, "id", id);
        ReflectionTestUtils.setField(run, "publicId", new UUID(0, id));
        return run;
    }


    static QualityRun run(long id, int daysAgo, ItemResult... items) {
        return run(id, daysAgo, "MEDIUM", null, items);
    }


    /** 개발자가 로컬에서 돌려 올린 평가다. */
    static QualityRun local(QualityRun run) {
        ReflectionTestUtils.setField(run, "source", EvalRunSource.LOCAL);
        return run;
    }


    static ItemResult passed(String question, ItemUsage usage) {
        return item(question, EvalItemStatus.PASSED, null, List.of(), usage);
    }


    static ItemResult failed(String question, String reason, ItemUsage usage, String... failures) {
        return item(question, "TIMED_OUT".equals(reason) ? EvalItemStatus.TIMED_OUT : EvalItemStatus.FAILED, reason, List.of(failures), usage);
    }


    static ItemResult skipped(String question) {
        return new ItemResult("demo", question, EvalItemStatus.SKIPPED, null, List.of(), 0, null, null, null, List.of(), false);
    }


    /** 도는 중에 서버가 다시 떠 실패로 닫힌 문항이다. 걸린 시간이 0 으로 남는다. */
    static ItemResult interrupted(String question) {
        return new ItemResult("demo", question, EvalItemStatus.RUNNING, null, List.of(), 0, NOW, null, null, List.of(), false).closedAs("INTERRUPTED");
    }


    static ItemResult item(String question, EvalItemStatus status, String reason, List<String> failures, ItemUsage usage) {
        return new ItemResult("demo", question, status, reason, failures, 1000, NOW, null, null, List.of(), false, List.of(), null, "tag", usage);
    }


    /** 앞 차례를 모두 마치고 이 번호의 차례가 {@code state} 인 문항이다. */
    static ItemResult atTurn(ItemResult item, int index, EvalTurnState state) {
        List<TurnTrace> turns = new ArrayList<>();
        for (int done = 1; done < index; done++) {
            turns.add(new TurnTrace(done, NOW, 100L, EvalTurnState.DONE, EvalTurnStep.ANSWER));
        }
        turns.add(new TurnTrace(index, NOW, null, state, EvalTurnStep.ANSWER));
        return item.withTurns(turns);
    }


    static ItemUsage cost(Long micros, String currency, ServedModel... served) {
        return new ItemUsage(1, 0, 100, 10, micros, currency, List.of(served), List.of());
    }


    static ServedModel served(PinnedModel model) {
        return new ServedModel(model.provider(), model.model(), null);
    }
}
