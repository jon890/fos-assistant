package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.chat.conversation.application.service.EvaluationSessions;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.quality.application.dto.ModelCallNotice;
import com.bifos.assistant.quality.application.dto.OpenedEval;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.EvalStartKey;
import com.bifos.assistant.quality.domain.EvalStartReceipt;
import com.bifos.assistant.quality.domain.EvalResult.PinnedModel;
import com.bifos.assistant.quality.domain.EvalResult.BundleResult;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession.MadeThing;
import com.bifos.assistant.quality.domain.EvalResult.TurnTrace;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import com.bifos.assistant.quality.domain.ScenarioResult.StepResult;
import com.bifos.assistant.quality.domain.ScenarioResult;
import com.bifos.assistant.quality.domain.ScenarioDefinition;
import com.bifos.assistant.quality.application.dto.OpenedScenario;
import com.bifos.assistant.quality.domain.type.EvalCleanupOutcome;
import com.bifos.assistant.quality.domain.type.EvalItemStatus;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.domain.type.QualityRunTrigger;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 평가 한 줄({@code kind} {@code EVAL})과 시나리오 한 줄({@code SCENARIO})의 쓰기를 맡는다. 쓰기마다 평가 DB 의 짧은 트랜잭션 하나다. 실행 슬롯을 바꾸는 쓰기는 {@link QualityRunSlot} 의 공통 시작
 * 잠금 아래에서 한다.
 *
 * <p>실행기는 Hermes 를 기다리는 동안 트랜잭션을 쥐지 않는다. 문항을 시작할 때 대화 번호를 먼저 적고 끝날 때 결과를 적어, 도중에 서버가 다시 떠도
 * 비울 대상이 남는다(docs/features/admin/agent-quality/design.md 의 「비우기」).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalRuns {

    static final String INTERRUPTED = "INTERRUPTED";

    private final EvalRunStore runs;
    private final AppUserRepository users;
    private final QualityRunSlot slot;
    private final Clock clock;
    private final QualityModelCalls modelCalls;
    private final ConversationWriter conversationWriter;
    private final EvalResponseTimes responseTimes;
    private final TransactionTemplate transactions;
    private final EvaluationSessions sessions;


    /** 수신과 평가 종료가 같은 잠금을 써서 이미 끝난 평가에 기록이 붙지 않는다. */
    public boolean receiveModelCall(String profile, ModelCallNotice notice) {
        return slot.exclusively(() -> modelCalls.receive(profile, notice));
    }


    String newModelSession(Long runId) {
        return RunSession.newQualitySessionId(requireRunning(runId).publicId());
    }


    private QualityRun requireRunning(Long runId) {
        QualityRun run = runs.findById(runId).orElseThrow();
        if (!run.running()) {
            throw new IllegalStateException("quality run already ended");
        }
        return run;
    }


    /**
     * 평가의 대화를 열고 첫 session 과 비울 것의 줄을 같은 비서 DB 트랜잭션에서 정한다. 모든 후속 turn 이 이 session 을 루트로 이어 쓴다. 줄의 주인이 평가의 공개
     * 번호라, 평가 DB 에 대화 번호를 적기 전에 서버가 멈춰도 {@link EvalCleaner} 가 이 대화를 찾아 비운다.
     *
     * @param synthetic 격리한 합성 문항의 session 으로 연다
     * @param model 이 대화의 모든 실행을 고정할 모델. 고정하지 않으면 null
     */
    Conversation openConversation(Long runId, boolean synthetic, ModelChoice model, Supplier<Conversation> opening) {
        QualityRun run = requireRunning(runId);
        String quality = RunSession.newQualitySessionId(run.publicId());
        String session = synthetic ? RunSession.syntheticSession(quality) : quality;
        Conversation opened = transactions.execute(status -> {
            Conversation conversation = opening.get();
            if (conversationWriter.assignSessionIfAbsent(conversation.id(), session) != 1) {
                throw new IllegalStateException("quality conversation already has a session");
            }
            sessions.hold(conversation.id(), run.publicId(), clock.instant(), model);
            return conversation;
        });
        opened.assignNewSession(session);
        return opened;
    }


    /** 판정에 쓰지 않는 대화라 남기지 않는다고 적는다. 비운 바로 뒤에 지우고, 끊겨도 보관 기간을 기다리지 않는다. */
    void discardAfterCleanup(Long conversationId) {
        sessions.deleteAfter(conversationId, clock.instant());
    }


    /** 실행이 평가 사용자의 기본 대화방을 쓰기 전에 비울 것의 줄을 더한다. */
    void holdRoom(Long runId, Long roomId) {
        sessions.hold(roomId, runs.findById(runId).orElseThrow().publicId(), clock.instant(), null);
    }


    /**
     * 실행 슬롯이 비었으면 새 줄을 만들고 슬롯을 쥔다. 공통 시작 잠금 아래 슬롯을 쥔 줄을 읽으므로 두 요청이 겹쳐도 하나만 만든다. 같은 그룹의 도는 평가가 쥐었으면 그
     * 줄을 돌려준다. 정리 기한이 지난 끝난 줄이나 실행 마감이 지난 도는 줄이 쥐었으면 격리하고 새 줄을 만든다. 도는 배포 뒤 확인은 막지 않는다(스펙 DECISION23).
     *
     * @param deadline 실행 마감. 지나도 돌면 다음 시작이 끝내고 슬롯을 놓는다. 없으면 null
     * @throws ApiException {@code EVALUATION_USER_MISSING}. 평가 사용자 행이 없다. {@code QUALITY_RUN_BUSY}. 다른 그룹의 실행이나 비우기를 마치지
     * 못한 실행이 슬롯을 쥐었다. 그 줄은 응답에 넣지 않는다
     */
    public OpenedEval open(Long evaluationUserId, List<String> bundleIds, String tier, int itemCount) {
        return open(evaluationUserId, bundleIds, tier, null, itemCount, null);
    }


    /**
     * 모델을 고정하고 실행 마감을 정한 평가도 여는 {@link #open(Long, List, String, int)} 이다. {@code model} 은 결과에 적고 실행기가 쓴다.
     *
     * @param deadline 실행 마감. 지나도 돌면 다음 시작이 끝내고 슬롯을 놓는다. 없으면 null
     */
    public OpenedEval open(Long evaluationUserId, List<String> bundleIds, String tier, PinnedModel model, int itemCount, Instant deadline) {
        return open(evaluationUserId, bundleIds, tier, model, itemCount, deadline, null);
    }


    /** 시작 번호가 있으면 실행을 선택한 그 트랜잭션에 접수 줄도 남긴다. */
    public OpenedEval open(Long evaluationUserId, List<String> bundleIds, String tier, PinnedModel model, int itemCount, Instant deadline,
        EvalStartKey key) {
        return slot.underLock(() -> {
            if (key != null) {
                Optional<QualityRun> previous = started(key);
                if (previous.isPresent()) {
                    return new OpenedEval(previous.get(), false);
                }
            }
            AppUser evaluation = users.findById(evaluationUserId)
                .orElseThrow(() -> new ApiException(ErrorCode.EVALUATION_USER_MISSING, "the evaluation user is missing"));
            if (key != null && !key.groupId().equals(evaluation.groupId())) {
                throw new ApiException(ErrorCode.QUALITY_EVAL_NOT_FOUND, "no such eval");
            }
            Optional<QualityRun> holder = slot.holder();
            if (holder.isPresent()) {
                QualityRun held = holder.get();
                if (held.running() && !held.pastDeadline(clock.instant()) && held.kind() == QualityRunKind.EVAL
                    && held.groupId().equals(evaluation.groupId())) {
                    return received(key, held, false);
                }
                if (!slot.isolateIfExpired(held)) {
                    throw new ApiException(ErrorCode.QUALITY_RUN_BUSY, "another quality run holds the slot");
                }
            }
            QualityRun created = QualityRun.startEval(evaluation.groupId(), QualityRunTrigger.ADMIN, itemCount,
                EvalResult.started(tier, model, bundleIds), clock.instant());
            created.limitUntil(deadline);
            created.occupySlot();
            return received(key, runs.save(created), true);
        });
    }


    /** 같은 요청의 앞 접수 줄은 실행이 끝났어도 돌려준다. 다른 조건으로 번호를 쓰면 거절한다. */
    Optional<QualityRun> started(EvalStartKey key) {
        return runs.findStartReceipt(key.groupId(), key.adminId(), key.requestId()).map(receipt -> {
            if (!receipt.matches(key.fingerprint())) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "eval start request id was used with other arguments");
            }
            return receiptRun(receipt);
        });
    }


    QualityRun startReceipt(Long groupId, Long adminId, UUID requestId) {
        return runs.findStartReceipt(groupId, adminId, requestId).map(this::receiptRun)
            .orElseThrow(() -> new ApiException(ErrorCode.QUALITY_EVAL_NOT_FOUND, "no such eval receipt"));
    }


    private QualityRun receiptRun(EvalStartReceipt receipt) {
        return runs.findById(receipt.runId())
            .filter(run -> run.groupId().equals(receipt.groupId()) && run.kind() == QualityRunKind.EVAL)
            .orElseThrow(() -> new ApiException(ErrorCode.QUALITY_EVAL_NOT_FOUND, "no such eval receipt"));
    }


    private OpenedEval received(EvalStartKey key, QualityRun run, boolean created) {
        if (key != null) {
            runs.saveStartReceipt(key.received(run.id()));
        }
        return new OpenedEval(run, created);
    }


    /**
     * 문항 결과를 적는다. 같은 문항의 앞 줄(시작 때 적은 줄)을 바꾼다. 마감으로 줄을 끝내는 쪽과 덮어쓰지 않게 공통 시작 잠금 안에서 적는다(rule-68). 줄이 이미
     * 끝났으면 {@code IllegalStateException} 이고 실행기가 멈춘다. 끝난 문항이면 첫 차례의 응답 시간을 붙여 적는다(응답 시간 추이 스펙 REQ11).
     */
    public void record(Long runId, ItemResult item) {
        if (EvalRunner.RULES.equals(item.reasonCode()) && item.rule() == null) {
            // 이름이 없으면 비서의 답이 틀린 것인지 화면이 나누지 못한다. 실패 문구에는 답의 일부가 들 수 있어 적지 않는다
            log.warn("어긴 규칙의 이름 없이 규칙 미달을 적는다 runId={} bundle={} question={}", runId, item.bundle(), item.question());
        }
        ItemResult recorded = item.status() == EvalItemStatus.RUNNING ? item : responseTimes.attach(item);
        slot.underLock(() -> {
            QualityRun run = runs.findById(runId).orElseThrow();
            run.recordEval(run.evalResult().withItem(recorded));
            runs.save(run);
            return null;
        });
    }


    /**
     * 도는 문항이 대화 밖에 만든 것 하나를 그 대화의 자리에 바로 적는다. 끊겨도 다시 비우기가 이 기록으로 찾는다(docs/features/admin/eval-screen-actions/design.md 의
     * 「저장」). 평가가 이미 끝났으면 적은 뒤 {@code IllegalStateException} 으로 실행기를 멈춘다.
     */
    void recordMade(Long runId, Long conversationId, MadeThing thing) {
        QualityRun run = runs.findById(runId).orElseThrow();
        sessions.made(conversationId, run.publicId(), thing);
        requireRunning(runId);
    }


    /** 도는 문항의 차례가 어디까지 왔는지 그 문항 줄에 적는다. 줄이 끝났으면 {@code IllegalStateException} 이다. */
    void recordTurns(Long runId, String bundle, String question, List<TurnTrace> turns) {
        changeRunning(runId, bundle, question, line -> line.withTurns(turns));
    }


    private void changeRunning(Long runId, String bundle, String question, UnaryOperator<ItemResult> change) {
        slot.underLock(() -> {
            QualityRun run = runs.findById(runId).orElseThrow();
            ItemResult line = run.evalResult().items().stream()
                .filter(item -> item.bundle().equals(bundle) && item.question().equals(question))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("no running eval item " + bundle + "/" + question));
            run.recordEval(run.evalResult().withItem(change.apply(line)));
            runs.save(run);
            return null;
        });
    }


    /**
     * 묶음 결과를 적고 줄을 끝낸다. 고른 묶음이 모두 통과해야 {@code PASSED} 다.
     *
     * <p>비우기 끝남도 같은 트랜잭션에서 적는다. 따로 적으면 끝난 줄을 읽은 쪽이 비우기 끝남이 적히기 전 상태를 볼 수 있다.
     *
     * @param stopped 실행기가 도중에 멈췄으면 참. 묶음 결과와 상관없이 {@code FAILED} 다
     * @param cleaned 모든 문항이 만든 것을 지웠으면 참. 줄에 비우기 끝남을 함께 적고 실행 슬롯을 놓는다
     */
    public QualityRun finish(Long runId, List<BundleResult> bundles, boolean stopped, boolean cleaned) {
        return finish(runId, bundles, stopped, EvalCleanupOutcome.of(cleaned));
    }


    QualityRun finish(Long runId, List<BundleResult> bundles, boolean stopped, EvalCleanupOutcome cleanup) {
        return slot.underLock(() -> finishLocked(runId, bundles, stopped, cleanup));
    }


    private QualityRun finishLocked(Long runId, List<BundleResult> bundles, boolean stopped, EvalCleanupOutcome cleanup) {
        QualityRun run = runs.findById(runId).orElseThrow();
        if (!run.running()) {
            settleCleanup(run, cleanup);
            return run;
        }
        // 마무리하지 못해 RUNNING 으로 남은 문항은 실패로 닫는다. 끝난 줄에 도는 문항이 남지 않게 한다.
        EvalResult closed = run.evalResult().withItems(item -> item.status() == EvalItemStatus.RUNNING
            ? item.closedAs(EvalRunner.RUN_FAILED)
            : item);
        run.recordEval(closed.withBundles(bundles));
        // 사람 비교만 남은 답변 품질 묶음은 옛 평가의 종료 코드처럼 통과로 센다.
        boolean passed = !stopped && !bundles.isEmpty() && bundles.stream().allMatch(bundle -> "PASSED".equals(bundle.status())
            || AnswerQualityJudge.PENDING_COMPARE.equals(bundle.status()));
        modelCalls.finish(run, !stopped && cleanup == EvalCleanupOutcome.CLEANED);
        run.finish(passed ? QualityRunStatus.PASSED : QualityRunStatus.FAILED, clock.instant());
        runs.save(run);
        settleCleanup(run, cleanup);
        return run;
    }


    /** 끝난 줄의 정리 결과를 적는다. 다시 시도할 정리가 없으면 그 트랜잭션에서 실행 슬롯을 놓는다. */
    void settleCleanup(Long runId, EvalCleanupOutcome cleanup) {
        slot.underLock(() -> {
            runs.findById(runId).ifPresent(run -> settleCleanup(run, cleanup));
            return null;
        });
    }


    private void settleCleanup(QualityRun run, EvalCleanupOutcome cleanup) {
        if (cleanup == EvalCleanupOutcome.RETRY || run.running()) {
            return;
        }
        EvalResult result = run.evalResult();
        if (!result.needsCleanup()) {
            return;
        }
        run.replaceEval(cleanup == EvalCleanupOutcome.CLEANED ? result.markCleaned() : result.abandonCleanup(clock.instant()));
        run.releaseSlot();
        runs.save(run);
    }


    /** 보관 기간이 지나 지운 대화의 링크를 비운다. 정리 결과와 같은 잠금으로 결과 JSON 을 함께 보호한다. */
    public void dropLinks(Long runId, Set<UUID> removed) {
        slot.underLock(() -> {
            runs.findById(runId).ifPresent(run -> {
                run.replaceEval(run.evalResult().withItems(item -> item.conversationPublicId() != null && removed.contains(item.conversationPublicId())
                    ? item.withoutLinks()
                    : item));
                runs.save(run);
            });
            return null;
        });
    }


    /** 비우기가 끝나지 않은 끝난 평가 줄이다. 다음 시작, 재기동, 하루 정리가 다시 비운다. */
    public List<Long> uncleaned() {
        return runs.findEnded(QualityRunKind.EVAL).stream()
            .filter(run -> run.evalResult().needsCleanup())
            .map(QualityRun::id)
            .toList();
    }


    /**
     * 서버가 다시 뜨거나 평가 DB 를 잃어 끊긴 평가를 끝낸다. 평가 DB 에 접속한 뒤 평가를 받기 전에 {@code EvalStartup} 이 부른다. 끝내지 못한 문항은 실패, 까닭 {@code INTERRUPTED} 로 적고 다시 돌리지 않는다(스펙 DECISION37). 알림은 보내지
     * 않는다. 실행 슬롯은 쥔 채 두고, 남은 것은 {@link EvalCleaner} 가 이어 비운 뒤 비우기 끝남과 함께 놓는다.
     */
    public void interruptRunning() {
        slot.underLock(() -> {
            for (QualityRun run : runs.findRunning(QualityRunKind.EVAL)) {
                EvalResult result = run.evalResult().withItems(item -> item.status() == EvalItemStatus.RUNNING
                    ? item.closedAs(INTERRUPTED)
                    : item);
                run.recordEval(result);
                modelCalls.finish(run, false);
                run.finish(QualityRunStatus.FAILED, clock.instant());
                runs.save(run);
                log.warn("서버가 다시 떠 끊긴 평가를 실패로 끝냈다 runId={}", run.id());
            }
            return null;
        });
    }


    /**
     * 실행 슬롯이 비었으면 새 줄을 만들고 쥔다. 같은 그룹의 도는 시나리오가 쥐었으면 그 줄을 돌려준다. 정리 기한이나 실행 마감이 지난 줄이 쥐었으면 격리하고 새 줄을
     * 만든다.
     *
     * @throws ApiException {@code QUALITY_RUN_BUSY}. 다른 그룹의 실행, 같은 그룹의 묶음 평가, 비우기를 마치지 못한 실행이 슬롯을 쥐었다. 그 줄은 응답에 넣지 않는다
     */
    OpenedScenario openScenario(Long evaluationUserId, ScenarioDefinition definition, Instant deadline) {
        return slot.underLock(() -> {
            AppUser evaluation = users.findById(evaluationUserId)
                .orElseThrow(() -> new ApiException(ErrorCode.EVALUATION_USER_MISSING, "the evaluation user is missing"));
            Optional<QualityRun> holder = slot.holder();
            if (holder.isPresent()) {
                QualityRun held = holder.get();
                if (held.running() && !held.pastDeadline(clock.instant()) && held.kind() == QualityRunKind.SCENARIO
                    && held.groupId().equals(evaluation.groupId())) {
                    return new OpenedScenario(held, false);
                }
                if (!slot.isolateIfExpired(held)) {
                    throw new ApiException(ErrorCode.QUALITY_RUN_BUSY, "another quality run holds the slot");
                }
            }
            QualityRun created = QualityRun.startScenario(evaluation.groupId(), QualityRunTrigger.ADMIN,
                ScenarioResult.started(definition), deadline, clock.instant());
            created.occupySlot();
            return new OpenedScenario(runs.save(created), true);
        });
    }


    /**
     * 시나리오 단계 결과를 바꿔 적는다. 마감으로 줄을 끝내는 쪽과 덮어쓰지 않게 공통 시작 잠금 안에서 줄이 돌 때만 적는다(rule-68).
     *
     * @return 적었으면 참. 줄이 이미 끝났으면 거짓이고 실행기는 남은 단계를 멈춘다
     */
    boolean recordStep(Long runId, StepResult step) {
        return slot.underLock(() -> {
            QualityRun run = runs.findById(runId).orElseThrow();
            if (!run.running()) {
                return false;
            }
            run.recordScenario(run.scenarioResult().withStep(step));
            runs.save(run);
            return true;
        });
    }


    /**
     * 시나리오 줄을 끝낸다. 모든 단계가 통과해야 {@code PASSED} 다. 마무리하지 못한 단계는 실행 오류로 닫는다. 비우기 끝남과 슬롯 반납을 같은 트랜잭션에서 적는다.
     *
     * @param cleaned 실행이 만든 것을 모두 지웠으면 참
     */
    QualityRun finishScenario(Long runId, boolean cleaned) {
        return finishScenario(runId, cleaned, true);
    }


    /**
     * 시나리오 줄을 끝낸다. 평가 session 밖에서 모델을 부른 단계(아침 브리핑)를 돌린 실행은 그 호출을 세지 못하므로 모델 호출 집계를 미완료로 닫는다.
     *
     * @param cleaned 실행이 만든 것을 모두 지웠으면 참
     * @param callsCovered 실행의 모델 호출이 모두 평가 session 에서 돌았으면 참
     */
    QualityRun finishScenario(Long runId, boolean cleaned, boolean callsCovered) {
        return slot.underLock(() -> {
            QualityRun run = runs.findById(runId).orElseThrow();
            if (run.running()) {
                Instant now = clock.instant();
                ScenarioResult closed = run.scenarioResult().withSteps(step -> step.closedIfRunning(ScenarioStepStatus.ERROR, ScenarioRunner.RUN_FAILED, now));
                run.recordScenario(closed);
                boolean passed = closed.steps().stream().allMatch(step -> step.status() == ScenarioStepStatus.PASSED);
                modelCalls.finish(run, cleaned && callsCovered);
                run.finish(passed ? QualityRunStatus.PASSED : QualityRunStatus.FAILED, now);
            }
            if (cleaned) {
                releaseIfCleaned(run);
            }
            return runs.save(run);
        });
    }


    /** 시나리오가 만든 것을 모두 지웠다고 적는다. 끝난 줄이면 슬롯도 놓는다. */
    void markScenarioCleaned(Long runId) {
        slot.underLock(() -> {
            runs.findById(runId).ifPresent(run -> {
                releaseIfCleaned(run);
                runs.save(run);
            });
            return null;
        });
    }


    private static void releaseIfCleaned(QualityRun run) {
        run.markCleaned();
        if (!run.running()) {
            run.releaseSlot();
        }
    }


    /** 시나리오의 지운 대화 링크를 비운다. 비우기 끝남과 슬롯 반납을 덮어쓰지 않게 공통 시작 잠금 안에서 적는다(rule-68). */
    public void dropScenarioLinks(Long runId, Set<UUID> removed) {
        slot.underLock(() -> runs.findById(runId).map(run -> {
            run.replaceScenario(run.scenarioResult().withSteps(step -> step.conversationPublicId() != null
                && removed.contains(step.conversationPublicId()) ? step.withoutLinks() : step));
            return runs.save(run);
        }));
    }


    /** 비우기가 끝나지 않은 끝난 시나리오 줄이다. */
    public List<Long> uncleanedScenarios() {
        return runs.findEnded(QualityRunKind.SCENARIO).stream()
            .filter(run -> !run.cleaned())
            .map(QualityRun::id)
            .toList();
    }


    /**
     * 서버가 다시 뜨거나 평가 DB 를 잃어 끊긴 시나리오를 끝낸다. 시작한 단계는 끊김, 시작하지 않은 단계는 미실행으로 남겨 제품의 기대 불일치와 나눈다. 다시 돌리지 않는다. 슬롯은
     * 쥔 채 두고 {@link EvalCleaner} 가 이어 비운 뒤 놓는다.
     */
    public void interruptRunningScenarios() {
        slot.underLock(() -> {
            Instant now = clock.instant();
            for (QualityRun run : runs.findRunning(QualityRunKind.SCENARIO)) {
                modelCalls.finish(run, false);
                run.expire(INTERRUPTED, now);
                runs.save(run);
                log.warn("서버가 다시 떠 끊긴 시나리오를 실패로 끝냈다 runId={}", run.id());
            }
            return null;
        });
    }
}
