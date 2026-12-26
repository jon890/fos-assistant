package com.bifos.assistant.taskcatalog.application;

import com.bifos.assistant.taskcatalog.application.dto.BasisState;
import com.bifos.assistant.taskcatalog.application.dto.PastBasisState;
import com.bifos.assistant.deploy.application.DeployIntake;
import com.bifos.assistant.deploy.application.dto.Admission;
import com.bifos.assistant.feedback.application.dto.ReactionRecord;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.proactive.check.suggest.application.TaskSuggestResults;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Ask;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Facts;
import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.taskcatalog.application.dto.EvaluationSuggestion;
import com.bifos.assistant.taskcatalog.application.dto.SuggestTargetPick;
import com.bifos.assistant.taskcatalog.application.dto.SuggestionStart;
import com.bifos.assistant.taskcatalog.application.dto.SuggestionsView;
import com.bifos.assistant.taskcatalog.config.TaskSuggestProperties;
import com.bifos.assistant.usecase.domain.UseCaseCategories;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 할 일 화면 추천 탭의 "비서의 제안" 이다(docs/features/agent/task-catalog/design.md 의 「제안의 하루와 상태(PR3)」, 「숨기기와 시작 기록(PR3)」).
 *
 * <p>그날 줄은 요청자의 비서 제안 살펴보기 줄 가운데 시작이 그날 04:00(서비스 시간대) 뒤인 마지막 줄이다. 상태 읽기는 실행을 열지 않는다. 준비 요청은 그날 줄이 없거나 실패한
 * 때만 배경 작업에 실행을 맡기고 바로 {@code PREPARING} 을 돌려준다. 배경 작업이 살펴보기 줄을 저장하기 전에도 상태 읽기가 {@code PREPARING} 이게 연 사용자를
 * 메모리에 든다. 모든 경로가 요청자의 기록만 읽고 쓴다. 숨기기, 시작, 되돌리기는 요청자의 사용자 줄을 잠근 트랜잭션 안에서 지금 제어를 보고 적는다(rule-68).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SuggestionCards {

    /** 지난 제안으로 입력에 넣는 기간이다. */
    static final Duration PAST = Duration.ofDays(30);
    /** 지난 제안으로 입력에 넣는 카드의 최대 수다. 최근 것부터 넣는다. */
    static final int PAST_MAX = 30;
    private static final int REQUEST_KEY_MAX = 100;

    private final LiveProperties<TaskSuggestProperties> properties;
    private final TaskSuggestResults results;
    private final CatalogBasisLedger bases;
    private final RepeatAskFacts repeatAsks;
    private final EntrustedWorks entrustedWorks;
    private final SuggestTargets targets;
    private final ProactiveCheckService checks;
    private final AppUserRepository users;
    private final DeployIntake intake;
    private final BackgroundTasks backgroundTasks;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;
    private final PlatformTransactionManager transactionManager;
    /** 준비 요청이 배경 작업에 실행을 맡겼고 그 작업이 아직 끝나지 않은 사용자다. */
    private final Set<Long> opening = ConcurrentHashMap.newKeySet();


    /** 그날 상태와 카드다. 실행을 열지 않는다. */
    public SuggestionsView state(CurrentUser user) {
        if (!properties.current().enabled()) {
            return SuggestionsView.NONE;
        }
        if (opening.contains(user.id())) {
            return SuggestionsView.PREPARING;
        }
        ProactiveCheck today = today(user.id()).orElse(null);
        if (today == null) {
            return SuggestionsView.NONE;
        }
        if (today.status() == CheckStatus.RUNNING) {
            return SuggestionsView.PREPARING;
        }
        if (today.status() != CheckStatus.SUCCEEDED || today.outcome() != CheckOutcome.FINDINGS) {
            return SuggestionsView.NONE;
        }
        Set<String> closed = bases.offToday(user.id(), dayStart(clock.instant()));
        return new SuggestionsView(SuggestionsView.State.READY,
            results.cardsOf(today).stream().filter(card -> !closed.contains(card.id())).toList());
    }


    /**
     * 탭을 열 때 한 번 보낸다. 그날 줄이 없거나 실패했으면 배경 작업에 실행을 맡기고 {@code PREPARING} 을 돌려준다. 그 밖에는 상태 읽기와 같은 답이다. 빈 결과로 끝난 날은
     * 다시 열지 않는다(스펙 DECISION16).
     */
    public SuggestionsView prepare(CurrentUser user) {
        if (!properties.current().enabled()) {
            return SuggestionsView.NONE;
        }
        if (!reopens(today(user.id()).orElse(null))) {
            return state(user);
        }
        if (opening.add(user.id())) {
            try {
                backgroundTasks.start("task-suggest-" + user.id(), () -> {
                    try {
                        open(user);
                    } finally {
                        opening.remove(user.id());
                    }
                });
            } catch (RuntimeException | Error ex) {
                opening.remove(user.id());
                throw ex;
            }
        }
        return SuggestionsView.PREPARING;
    }


    /**
     * 비서 제안 실행을 연다. 열었으면 참이다. 설정이 꺼졌거나, 배포 중이거나, 기본 비서가 없거나 쓸 수 없거나, 사용자 자리가 없거나, 그날 줄이 이미 돌거나 결과를 냈으면
     * 열지 않고 거짓이다. 04:00 작업과 준비 요청이 같은 입구로 연다.
     */
    public boolean open(CurrentUser user) {
        if (!properties.current().enabled()) {
            return false;
        }
        Optional<Admission> admitted = intake.admitAuto();
        if (admitted.isEmpty()) {
            log.info("배포 중이라 비서 제안을 열지 않았다 userId={}", user.id());
            return false;
        }
        try (Admission admission = admitted.get()) {
            return launch(user, false);
        } catch (ApiException ex) {
            log.info("비서 제안을 열지 못했다 userId={} code={}", user.id(), ex.code());
            return false;
        } catch (RuntimeException ex) {
            log.warn("비서 제안을 열지 못했다 userId={}", user.id(), ex);
            return false;
        }
    }


    /** 기본 비서와 맡길 곳을 골라 비서 제안 실행을 연다. 고르지 못하면 열지 않고 거짓이다. {@code evaluation} 이면 하루 한도에서 뺀다. */
    private boolean launch(CurrentUser user, boolean evaluation) {
        Optional<SuggestTargetPick> picked = targets.of(user);
        if (picked.isEmpty()) {
            log.info("기본 비서가 없거나 판정 plugin 이 없어 비서 제안을 열지 않았다 userId={}", user.id());
            return false;
        }
        checks.startTaskSuggest(user, picked.get().primary().code(), picked.get().delegates(), context(user, picked.get().services()), evaluation);
        log.info("비서 제안을 열었다 userId={} delegates={}", user.id(), picked.get().delegates().size());
        return true;
    }


    /**
     * 평가 전용 사용자의 비서 제안을 지금 한 번 연다(docs/features/admin/scenario-checks/flow.md 의 "비서 제안 발화"). 입력과 실행은 {@link #open} 과 같고, 켜기 설정과
     * 하루 한 번 제한을 보지 않으며 실행을 평가로 적어 하루 한도에서 뺀다. 앞 평가가 남긴 끝난 제안 줄은 열기 전에 지운다.
     *
     * @return 연 살펴보기 줄 번호. 배포 중이거나 기본 비서를 쓸 수 없으면 비어 있다
     * @throws IllegalArgumentException 평가 전용 사용자가 아니다. 이때 아무 줄도 지우지 않는다
     * @throws ApiException 앞 실행이 아직 돌거나 사용자 자리가 없다
     */
    public Optional<Long> openEvaluation(CurrentUser user) {
        if (users.findById(user.id()).filter(AppUser::evaluation).isEmpty()) {
            throw new IllegalArgumentException("only the evaluation user can fire an evaluation suggestion");
        }
        Optional<Admission> admitted = intake.admitAuto();
        if (admitted.isEmpty()) {
            return Optional.empty();
        }
        try (Admission admission = admitted.get()) {
            results.forgetEnded(user.id());
            return launch(user, true) ? today(user.id()).map(ProactiveCheck::id) : Optional.empty();
        }
    }


    /** {@link #openEvaluation} 이 연 실행의 지금 상태다. 줄이 없으면 비어 있다. */
    public Optional<EvaluationSuggestion> pollEvaluation(Long checkId) {
        return results.find(checkId).map(check -> new EvaluationSuggestion(check.status(), check.outcome(), check.conversationId(), results.cardsOf(check)));
    }


    /**
     * 그 제안을 시작했다고 적고 목표 글과 단계를 돌려준다. 그날 카드에 없는 번호(남의 번호, 지난 날의 번호)면 아무것도 적지 않는다.
     *
     * @throws ApiException 그날 카드에 없으면 {@code TASK_SUGGESTION_NOT_FOUND}
     */
    public SuggestionStart start(CurrentUser user, String id) {
        return locked(user.id(), () -> {
            SuggestedCard card = todayCard(user.id(), id)
                .orElseThrow(() -> new ApiException(ErrorCode.TASK_SUGGESTION_NOT_FOUND, "task suggestion not found"));
            bases.start(user.id(), id);
            return new SuggestionStart(card.goal(), card.steps(), card.evidence());
        });
    }


    /**
     * 그 제안을 숨긴다. 그날 카드에 없는 번호면 아무것도 하지 않는다.
     *
     * @param requestKey 재전송을 한 사건으로 합치는 열쇠. 없으면 null
     */
    public void hide(CurrentUser user, String id, String requestKey) {
        if (requestKey != null && (requestKey.isBlank() || requestKey.length() > REQUEST_KEY_MAX)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "requestKey must be 1 to 100 characters");
        }
        locked(user.id(), () -> {
            if (todayCard(user.id(), id).isPresent()) {
                bases.hide(user.id(), id, requestKey);
            }
            return null;
        });
    }


    /**
     * 그 제안을 빼 달라고 했다고 적는다. 그날 목록에서만 빠지고 다음 제안에서 같은 근거를 막지 않는다. 그날 카드에 없는 번호면 아무것도 하지 않고, 다시 보내도 한 줄이다.
     */
    public void exclude(CurrentUser user, String id) {
        locked(user.id(), () -> {
            if (todayCard(user.id(), id).isPresent()) {
                bases.exclude(user.id(), id, dayStart(clock.instant()));
            }
            return null;
        });
    }


    /** 화면에 보인 제안을 적는다. 그날 카드에 없는 번호(남의 번호, 지난 날의 번호)는 조용히 버린다. 카드마다 제안 하루에 한 줄이다. */
    public void seen(CurrentUser user, List<String> ids) {
        LocalDate day = dayStart(clock.instant()).atZone(serviceTime.zone()).toLocalDate();
        locked(user.id(), () -> {
            todayCards(user.id()).map(SuggestedCard::id).filter(ids::contains).distinct().forEach(id -> bases.seen(user.id(), id, day));
            return null;
        });
    }


    /** 숨긴 그 제안을 되돌린다. 요청자가 숨긴 근거만 되돌리고, 없으면 아무것도 하지 않는다. */
    public void restore(CurrentUser user, String id) {
        locked(user.id(), () -> {
            bases.restore(user.id(), id);
            return null;
        });
    }


    /** 그 시각이 든 제안 하루의 시작이다. 서비스 시간대의 {@code day-start} 이고, 그 시각 전이면 전날의 시작이다. */
    public Instant dayStart(Instant now) {
        ZonedDateTime local = now.atZone(serviceTime.zone());
        ZonedDateTime start = local.toLocalDate().atTime(properties.current().dayStart()).atZone(serviceTime.zone());
        return (local.isBefore(start) ? start.minusDays(1) : start).toInstant();
    }


    /** 그날 줄이다. */
    Optional<ProactiveCheck> today(Long userId) {
        List<ProactiveCheck> rows = results.since(userId, dayStart(clock.instant()));
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getLast());
    }


    /** 그날 줄이 없거나, 실패했거나, 멈췄거나, 결과를 읽지 못했으면 다시 연다. 도는 줄과 결과를 낸 줄은 다시 열지 않는다. */
    private static boolean reopens(ProactiveCheck today) {
        return today == null || today.status() != CheckStatus.RUNNING && !(today.status() == CheckStatus.SUCCEEDED
            && (today.outcome() == CheckOutcome.FINDINGS || today.outcome() == CheckOutcome.NOTHING_NEW));
    }


    /** 그날 저장한 카드 가운데 그 번호다. 숨기거나 빼 달라고 했거나 시작한 카드도 찾는다. */
    private Optional<SuggestedCard> todayCard(Long userId, String id) {
        return todayCards(userId).filter(card -> card.id().equals(id)).findFirst();
    }


    /** 그날 저장한 카드 모두다. 숨기거나 빼 달라고 했거나 시작한 카드도 있다. */
    private Stream<SuggestedCard> todayCards(Long userId) {
        return today(userId)
            .filter(check -> check.status() == CheckStatus.SUCCEEDED && check.outcome() == CheckOutcome.FINDINGS)
            .stream()
            .flatMap(check -> results.cardsOf(check).stream());
    }


    /**
     * 제안 실행의 입력 재료다. 읽지 못한 구역은 읽지 못한 것으로 남기고 연다. 예약 카드는 쉬는 제안 구역이 따로 있어 지난 제안에서 빼되, 빼 달라고 한 것은 쉬지 않으므로 넣는다. 지난 제안은 최근 것부터이되 시작한
     * 카드를 먼저 두어, 이미 맡긴 일이 {@link #PAST_MAX} 에 밀려 빠지지 않게 한다.
     */
    private SuggestContext context(CurrentUser user, List<String> services) {
        Instant now = clock.instant();
        Facts<Ask> asks = repeatAsks.asks(user, now);
        Map<String, ReactionRecord> controls = bases.controls(user.id());
        Set<String> seen = bases.seenSince(user.id(), now.minus(PAST));
        List<SuggestContext.PastCard> past = new ArrayList<>();
        boolean pastComplete = true;
        for (ProactiveCheck check : results.since(user.id(), now.minus(PAST)).reversed()) {
            if (check.status() == CheckStatus.SUCCEEDED && check.outcome() == CheckOutcome.FINDINGS) {
                List<SuggestedCard> cards = results.cardsOf(check);
                pastComplete &= !cards.isEmpty();
                cards.stream()
                    .filter(card -> !card.repeat() || CatalogBasisLedger.state(controls.get(card.id())) == BasisState.EXCLUDED)
                    .map(card -> new SuggestContext.PastCard(card.title(), card.basis(),
                        CatalogBasisLedger.pastState(controls.get(card.id()), seen.contains(card.id())).name(),
                        CatalogBasisLedger.excludedAt(controls.get(card.id())), card.repeat()))
                    .forEach(past::add);
            }
        }
        List<SuggestContext.Category> categories = IntStream.range(0, UseCaseCategories.IDS.size())
            .mapToObj(index -> new SuggestContext.Category(UseCaseCategories.IDS.get(index), UseCaseCategories.LABELS.get(index)))
            .toList();
        past.sort(Comparator.comparing(card -> !PastBasisState.STARTED.name().equals(card.state())));
        return new SuggestContext(dayStart(now), entrustedWorks.of(user), entrustedWorks.finished(user, now), past.stream().limit(PAST_MAX).toList(),
            pastComplete, categories, asks, repeatAsks.of(user, now, asks, controls), services);
    }


    /** 사용자 줄을 잠근 새 트랜잭션에서 읽고 적는다(rule-68). */
    private <T> T locked(Long userId, Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            users.findByIdForUpdate(userId);
            return work.get();
        });
    }
}
