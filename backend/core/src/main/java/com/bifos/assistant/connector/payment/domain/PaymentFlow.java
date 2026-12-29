package com.bifos.assistant.connector.payment.domain;

import java.time.Instant;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 결제 묶음의 상태다. 묶음 첫 줄의 {@code payment_flow} 칸에 봉인한다. 칸의 뜻은
 * docs/features/connectors/payment-handoff/design.md 의 「결제 묶음과 승인값의 보관」 이 갖는다. 바꾸는 메서드는 새 값을 돌려준다.
 *
 * @param scope 묶음을 이어 갈 일
 * @param orderSince 주문을 찾는 하한. 묶음이 끝날 때까지 바꾸지 않는다
 * @param orderSheet 주문서 넘기기에서 처음 보고한 주문서 요약. 없으면 null
 * @param sheet 지금 넘긴 주문서의 요약. 없으면 null
 * @param attemptActionId 지금 시도의 승인 줄 번호. 주문서 묶음과 새 승인 카드를 기다리는 동안은 null
 * @param retried 지금 시도에서 다시 누르기나 다시 열기를 했는가
 * @param checkFrom {@code CHECKING} 에 들어온 길. 그 밖의 상태에서는 null
 * @param reapprovalCard {@code REAPPROVING} 에서 새 승인 카드가 묶음에 붙었는가
 * @param lookup 내역을 기다리면 그 요청. 내역을 읽은 뒤 완료나 결과 모름으로 닫혔으면 그 마지막 요청이고, 늦게 온 보고가 어느 결제의 것인지 번호로 찾는다. 그 밖에는 null
 * @param wrapClicks 이번 {@code WRAPPING} 에서 카드 없이 누른 팝업 거절 단추 수. 다른 상태로 가면 0 이다
 * @param resumed 지금 시도가 할 일의 "지금 하기" 로 이어 간 시도인가. 새 넘기기가 생기거나 새 결제를 보내면 거짓이다
 * @param opened 지금 넘기기를 사람이 한 번이라도 열었는가. 새 넘기기가 생기면 거짓이다
 * @param followUpId 할 일로 내렸으면 그 할 일 번호. 할 일이 열린 동안 남는다
 * @param choice 마지막 선택으로 구매할 때 제출한 시도와 금액. 이전 결제 방식이면 null
 * @param deferredOnce 한 번이라도 할 일로 내렸는가. 맡긴 일 카드가 묶음의 끝 상태를 따를지 정한다
 * @param stoppedAt 그만두거나 할 일을 닫아 사람이 묶음을 끝낸 시각. 상태 JSON 에 기록하며 구매 일치는 질문 번호로 확인한다. 이전 데이터에는 없을 수 있다
 * @param confirmedAt 서버가 결제를 확인해 묶음을 닫은 시각. 확인하지 않았으면 null 이다
 * @param timeAsked 지금 시도에서 날짜만 온 내역 보고를 닫지 않고 주문 시각을 한 번 되물었는가. 이번 결제일 수 있는 주문이 있었다는 뜻이라, 화면을 다시 열거나 넘긴 상태로 돌아가 내역을
 * 새로 읽어도 남는다
 * @param settlement 완료로 닫은 결제를 누가 냈는지. 완료가 아니거나 이 칸이 생기기 전에 닫았으면 null 이다
 * @param reopenFailed 내역에 주문이 없음을 확인하고 주문서를 다시 여는 중에 결과 모름으로 닫혔는가. 다시 여는 사이 사람이 화면을 열면 내역 읽기로 돌아가므로 거짓이다
 * @param answers 내역의 주문이 이번 결제가 맞는지 사용자에게 물은 줄과 다른 주문이라고 답한 줄
 */
public record PaymentFlow(PaymentKind kind, Scope scope, Instant orderSince, PaymentSheet orderSheet, PaymentSheet sheet, Long attemptActionId,
    boolean retried, PaymentPhase phase, PaymentEntry checkFrom, boolean reapprovalCard, Lookup lookup, int wrapClicks, boolean resumed,
    boolean opened, Long followUpId, boolean deferredOnce, ChoicePayment choice, Instant stoppedAt, Instant confirmedAt,
    Boolean timeAsked, Boolean reopenFailed, PaymentSettlement settlement, OrderAnswers answers) {

    public PaymentFlow(PaymentKind kind, Scope scope, Instant orderSince, PaymentSheet orderSheet, PaymentSheet sheet, Long attemptActionId,
        boolean retried, PaymentPhase phase, PaymentEntry checkFrom, boolean reapprovalCard, Lookup lookup, int wrapClicks, boolean resumed,
        boolean opened, Long followUpId, boolean deferredOnce, ChoicePayment choice) {
        this(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup, wrapClicks, resumed,
            opened, followUpId, deferredOnce, choice, null, null, false, false, null, OrderAnswers.NONE);
    }


    private static final int MAX_PRODUCT_NAME = 60;
    private static final Pattern NOT_IN_NAME = Pattern.compile("[\\s\\p{Cntrl}\\p{Cf}\\p{Zl}\\p{Zp}\"'`“”‘’「」『』<>\\[\\]]+");
    private static final JsonMapper JSON = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();


    public PaymentFlow {
        Objects.requireNonNull(kind);
        Objects.requireNonNull(scope);
        Objects.requireNonNull(orderSince);
        Objects.requireNonNull(phase);
        // 이 칸이 생기기 전에 봉인한 묶음에는 값이 없다. 열지 못하면 진행 중인 결제를 끝난 것으로 보므로 거짓으로 읽는다
        timeAsked = Boolean.TRUE.equals(timeAsked);
        reopenFailed = Boolean.TRUE.equals(reopenFailed);
        answers = answers == null ? OrderAnswers.NONE : answers;
        // 질문은 물은 카드가 넘어가 있는 동안만 답을 받는다. 다른 상태로 옮기는 길마다 지우지 않게 여기서 한 번에 비운다
        boolean handed = phase == PaymentPhase.HANDED || phase == PaymentPhase.CHECKING;
        answers = handed ? answers : answers.closed();
        answers = phase == PaymentPhase.LOOKUP ? answers : answers.checked();
        answers = handed || phase == PaymentPhase.LOOKUP ? answers : answers.settled();
        // 이어 간 뒤 새로 결제를 보냈으면 그 결제의 확인이다. 할 일로 돌리면 결과를 모르는 결제를 다시 시작하게 된다
        resumed = resumed && (lookup == null || lookup.entry() == PaymentEntry.RESUME);
    }


    private PaymentFlow facts(boolean asked, boolean failed) {
        return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup, wrapClicks,
            resumed, opened, followUpId, deferredOnce, choice, stoppedAt, confirmedAt, asked, failed, settlement, answers);
    }


    /** 새로 고르는 동안 사람이 앞 결제 화면을 열었다. 제출을 시도마다 기록하지 않는 결제면 그대로다. */
    public PaymentFlow viewed(Instant at) {
        return choosing(sent -> sent.viewed(at));
    }


    /** 결제를 보낸 뒤 그 결제의 탭에서 본 주소를 기억한다. 상태와 기다림은 그대로다. */
    public PaymentFlow seen(String browser, String address) {
        return choosing(sent -> sent.seen(browser, address));
    }


    /** 주문 내역이나 완료로 판단한 화면의 주소를 기억에서 뺀다. */
    public PaymentFlow released(String address) {
        return choosing(sent -> sent.released(address));
    }


    private PaymentFlow choosing(UnaryOperator<ChoicePayment> change) {
        return choice == null ? this : new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup, wrapClicks,
            resumed, opened, followUpId, deferredOnce, change.apply(choice), stoppedAt, confirmedAt, timeAsked, reopenFailed, settlement, answers);
    }


    /** 완료로 닫은 결제를 누가 냈는지 남긴다. 다른 상태로 가면 비운다. */
    public PaymentFlow settled(PaymentSettlement next) {
        return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup, wrapClicks,
            resumed, opened, followUpId, deferredOnce, choice, stoppedAt, confirmedAt, timeAsked, reopenFailed, next, answers);
    }


    /** 사용자에게 묻고 답받은 줄을 지닌 채 다음 상태를 만든다. */
    private PaymentFlow next(PaymentKind kind, Scope scope, Instant orderSince, PaymentSheet orderSheet, PaymentSheet sheet, Long attemptActionId,
        boolean retried, PaymentPhase phase, PaymentEntry checkFrom, boolean reapprovalCard, Lookup lookup, int wrapClicks, boolean resumed,
        boolean opened, Long followUpId, boolean deferredOnce, ChoicePayment choice) {
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup, wrapClicks, resumed,
            opened, followUpId, deferredOnce, choice, null, null);
    }


    private PaymentFlow next(PaymentKind kind, Scope scope, Instant orderSince, PaymentSheet orderSheet, PaymentSheet sheet, Long attemptActionId,
        boolean retried, PaymentPhase phase, PaymentEntry checkFrom, boolean reapprovalCard, Lookup lookup, int wrapClicks, boolean resumed,
        boolean opened, Long followUpId, boolean deferredOnce, ChoicePayment choice, Instant stoppedAt, Instant confirmedAt) {
        return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup, wrapClicks,
            resumed, opened, followUpId, deferredOnce, choice, stoppedAt, confirmedAt, false, false, null, answers);
    }


    /**
     * 지금 화면을 넘긴 채 내역의 줄이 이번 결제가 맞는지 사용자에게 물었다.
     *
     * @param card 그 결제 카드의 줄 번호
     * @param lines 짚어 물은 줄
     * @param unclear 짚지 못한 줄까지 이번 결제일 수 있는 줄 모두
     */
    public PaymentFlow asking(Long card, List<PaymentOrderReport.Line> lines, List<PaymentOrderReport.Line> unclear, Instant now, ZoneId zone) {
        return handed(null).answering(answers.asking(card, lines, unclear, now, zone));
    }


    /**
     * 물은 줄이 다른 주문이라는 답을 받아 내역을 새로 읽는다. 물은 뒤에 생긴 주문이나 묻지 못한 주문이 있을 수 있어 바로 다시 열지 않는다. 사용자가 이어 가라고 한 것이라 다시 열기
     * 한 번과 시각 되묻기를 새로 센다.
     */
    public PaymentFlow recheckingOrders(Lookup request) {
        return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, attemptActionId, false, PaymentPhase.LOOKUP, null, false, Objects.requireNonNull(request), 0,
            resumed, opened, followUpId, deferredOnce, choice, null, null, false, false, null, answers.differentOrders(Objects.requireNonNull(request.answerExecutionId())));
    }


    private PaymentFlow answering(OrderAnswers told) {
        return new PaymentFlow(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup, wrapClicks,
            resumed, opened, followUpId, deferredOnce, choice, stoppedAt, confirmedAt, timeAsked, reopenFailed, settlement, told);
    }


    /**
     * 같은 내역 읽기를 이어 기다리며 주문 시각을 되물었다고 표시한다.
     *
     * @param lines 보고에서 이번 결제일 수 있던 줄
     */
    public PaymentFlow askedTime(List<PaymentOrderReport.Line> lines, ZoneId zone) {
        return facts(true, reopenFailed).answering(answers.askedTime(lines, zone));
    }


    public static PaymentFlow submitting(Scope scope, ChoicePayment.Attempt attempt) {
        return new PaymentFlow(PaymentKind.LAST_CHOICE, scope, attempt.sentAt(), attempt.sheet(), attempt.sheet(), null, false,
            PaymentPhase.RESUBMITTING, null, false, null, 0, false, false, null, false, new ChoicePayment(List.of(attempt)));
    }


    /** 두 내역을 확인한 권한은 한 번만 소비하고 최초 제출 시각은 유지한다. */
    public PaymentFlow sendingAgain(ChoicePayment.Attempt attempt) {
        boolean retry = phase == PaymentPhase.REOPENING;
        if (kind != PaymentKind.LAST_CHOICE || retried || (!retry && phase != PaymentPhase.REAPPROVING)
            || retry != choice.current().offerId().equals(attempt.offerId())) {
            throw new IllegalStateException("payment not waiting for choice");
        }
        return next(kind, scope, orderSince, orderSheet, attempt.sheet(), null, retry, PaymentPhase.RESUBMITTING,
            null, false, null, 0, resumed, false, followUpId, deferredOnce, choice.append(attempt));
    }


    /**
     * 결제를 보내기 전에 이미 들어간 주문을 찾는 대조에만 쓰고 저장하지 않는다. 앞서 보낸 시도의 주문이 늦게 나타날 수 있어 그 시도와 찾는 하한을 함께 남긴다.
     */
    public PaymentFlow expecting(ChoicePayment.Attempt attempt) {
        Instant since = attempt.sentAt().isBefore(orderSince) ? attempt.sentAt() : orderSince;
        return next(kind, scope, since, orderSheet, attempt.sheet(), null, false, PaymentPhase.RESUBMITTING, null, false, null, 0, false,
            false, null, false, choice.append(attempt));
    }


    /** 누르기 전 중단이 입증됐다. 앞서 전송한 주문과 재시도 기한은 그대로 둔다. */
    public PaymentFlow notSent() {
        if (kind != PaymentKind.LAST_CHOICE || phase != PaymentPhase.RESUBMITTING) {
            throw new IllegalStateException("payment not submitting");
        }
        var attempts = choice.attempts();
        if (attempts.size() == 1) {
            return withPhase(PaymentPhase.NOT_SENT);
        }
        var previous = new ChoicePayment(attempts.subList(0, attempts.size() - 1));
        return next(kind, scope, orderSince, orderSheet, previous.current().sheet(), null, false,
            retried ? PaymentPhase.REOPENING : PaymentPhase.REAPPROVING, null, false, null, 0, resumed, false, followUpId, deferredOnce, previous);
    }


    /**
     * 비서가 결제를 두 번 이상 제출했으면 그 횟수를 적은 글이다. 결과를 모르는 결제를 전할 때 앞세워, 두 번 제출한 결제를 한 번이라고 전하지 않게 한다. 한 번이거나 횟수를
     * 기록하지 않는 결제면 빈 글이다. 누르기 전에 멈춘 시도는 {@link #notSent} 가 빼서 세지 않는다.
     */
    public String submitCountFact() {
        return choice == null || choice.attempts().size() < 2 ? "" : "결제를 " + choice.attempts().size() + "번 제출했다. ";
    }


    /** 인증 넘기기로 시작한 묶음이다. 첫 시도는 묶음 첫 줄인 승인 줄이다. */
    public static PaymentFlow authentication(Scope scope, Instant firstClaim, long approvalActionId) {
        return new PaymentFlow(PaymentKind.AUTH, scope, firstClaim, null, null, approvalActionId, false, PaymentPhase.HANDED, null, false, null, 0,
            false, false, null, false, null);
    }


    /** 주문서 넘기기로 시작한 묶음이다. 요약이 없으면(사람 몫 멈춤) {@code sheet} 가 null 이다. */
    public static PaymentFlow orderSheet(Scope scope, Instant handedAt, PaymentSheet sheet) {
        return new PaymentFlow(PaymentKind.ORDER_SHEET, scope, handedAt, sheet, sheet, null, false, PaymentPhase.HANDED, null, false, null, 0, false,
            false, null, false, null);
    }


    /** 묶음을 이어 갈 일이다. 맡긴 일이면 그 하위 작업, 없으면 대화의 기본 비서다. */
    public record Scope(Long subtaskId, Long conversationId) {

        public Scope {
            if (subtaskId == null && conversationId == null) {
                throw new IllegalArgumentException("payment scope needs a subtask or a conversation");
            }
        }
    }

    /**
     * 기다리는 내역 읽기 요청이다.
     *
     * @param withinResubmit 내역 읽기를 시작할 때 넘긴 때에서 다시 누를 수 있는 시간 안이었는가
     * @param answerExecutionId 다른 주문이라는 사용자 답으로 시작한 내역 읽기면 그 답을 받은 실행. 그 밖은 null
     */
    public record Lookup(UUID lookupId, Set<PaymentOrderReport.Source> sources, PaymentEntry entry, Instant startedAt, boolean withinResubmit, Long answerExecutionId) {

        public Lookup(UUID lookupId, Set<PaymentOrderReport.Source> sources, PaymentEntry entry, Instant startedAt, boolean withinResubmit) {
            this(lookupId, sources, entry, startedAt, withinResubmit, null);
        }


        public Lookup {
            Objects.requireNonNull(lookupId);
            sources = Set.copyOf(sources);
            Objects.requireNonNull(entry);
            Objects.requireNonNull(startedAt);
        }


        public Lookup entered(PaymentEntry next) {
            return new Lookup(lookupId, sources, next, startedAt, withinResubmit, answerExecutionId);
        }
    }


    /**
     * 안내에 넣을 상품 이름이다. 비서가 화면에서 읽은 바깥 글이라, 서버 문장이나 지시로 읽히지 않게 따옴표와 괄호, 줄바꿈을 빼고 길이를 자른다. 읽지 못했으면 비어 있다.
     */
    public Optional<String> productName() {
        return named(PaymentSheet::product);
    }


    /** 안내에 넣을 사이트 이름이다. 상품 이름과 같은 바깥 글이라 같게 다듬는다. */
    public Optional<String> siteName() {
        return named(PaymentSheet::siteName);
    }


    public Optional<Long> amountKrw() {
        return Stream.of(sheet, orderSheet).filter(Objects::nonNull).map(PaymentSheet::amountKrw).filter(Objects::nonNull).findFirst();
    }


    private Optional<String> named(Function<PaymentSheet, String> value) {
        return Stream.of(sheet, orderSheet).filter(Objects::nonNull).map(value).filter(Objects::nonNull)
            .map(found -> NOT_IN_NAME.matcher(found).replaceAll(" ").strip()).filter(name -> !name.isEmpty()).findFirst()
            .map(name -> name.codePointCount(0, name.length()) > MAX_PRODUCT_NAME
                ? name.substring(0, name.offsetByCodePoints(0, MAX_PRODUCT_NAME)).strip() + "…" : name);
    }


    /**
     * 다른 상태로 옮긴다. 판단 길과 내역 요청은 비우고, 결과 모름으로 닫을 때만 마지막 내역 요청을 남긴다. 주문서를 다시 여는 중에 결과 모름으로 닫히면 그 사실을 남긴다. 끝난 묶음을
     * 대화에서 다시 찾을 때는 시각을 다시 물을 수 있게 되물은 표시를 비운다.
     */
    public PaymentFlow withPhase(PaymentPhase next) {
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, next, null, reapprovalCard && next == PaymentPhase.REAPPROVING,
            next == PaymentPhase.UNKNOWN ? lookup : null, 0, resumed, opened, followUpId, deferredOnce, choice, next == PaymentPhase.STOPPED ? stoppedAt : null, null)
                .facts(timeAsked && !next.ended(), phase == PaymentPhase.REOPENING && next == PaymentPhase.UNKNOWN);
    }


    /** 중단 시각을 보존해 이미 시작한 이어하기가 주문서를 다시 넘기지 못하게 한다. */
    public PaymentFlow stopped(Instant at) {
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, PaymentPhase.STOPPED, null, false, null, 0,
            resumed, opened, followUpId, deferredOnce, choice, Objects.requireNonNull(at), null);
    }


    /** 사람이 결제 할 일을 끝냄으로 닫았다. 그 전에 돌던 답의 늦은 주문서를 가리려고 시각을 남긴다. */
    public PaymentFlow todoDone(Instant at) {
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, PaymentPhase.TODO_DONE, null, false, null, 0,
            resumed, opened, followUpId, deferredOnce, choice, Objects.requireNonNull(at), null);
    }


    /** 사람이 결제 할 일을 하지 않기로 닫았다. 결제했는지는 모른다. {@link #todoDone} 과 같은 까닭으로 시각을 남긴다. */
    public PaymentFlow todoClosed(Instant at) {
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, PaymentPhase.TODO_CLOSED, null, false, null, 0,
            resumed, opened, followUpId, deferredOnce, choice, Objects.requireNonNull(at), null);
    }


    /** 결제를 확인해 닫는다. 확인한 실행과 그 뒤에 시작한 실행을 가리려고 시각을 남긴다. */
    public PaymentFlow confirmed(PaymentPhase next, Instant at) {
        if (!next.confirmed()) {
            throw new IllegalArgumentException("confirmed phase");
        }
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, next, null, false, lookup, 0,
            resumed, opened, followUpId, deferredOnce, choice, null, Objects.requireNonNull(at));
    }


    /** 화면 판단을 시작한다. */
    public PaymentFlow checking(PaymentEntry from) {
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, PaymentPhase.CHECKING, Objects.requireNonNull(from), false, null, 0,
            resumed, true, followUpId, deferredOnce, choice).facts(timeAsked, false);
    }


    /** 판단 중에 온 마침 단추로 들어온 길만 바꾼다. */
    public PaymentFlow finishedWhileChecking() {
        if (phase == PaymentPhase.CHECKING) {
            return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, PaymentEntry.FINISH, reapprovalCard, lookup, 0, resumed, opened, followUpId, deferredOnce, choice).facts(timeAsked, false);
        }
        if (phase == PaymentPhase.LOOKUP && lookup != null) {
            return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup.entered(PaymentEntry.FINISH), 0, resumed, opened, followUpId, deferredOnce, choice).facts(timeAsked, false);
        }
        return this;
    }


    /** 지금 시도가 결제되지 않은 것을 내역에서 확인했는지 적는다. 제출을 시도마다 기록하지 않는 결제면 그대로다. */
    public PaymentFlow unpaid(boolean seen) {
        return choosing(sent -> sent.unpaid(seen));
    }


    /** 내역을 새로 읽는 동안은 앞서 결제되지 않았다고 본 기록을 쓰지 않는다. */
    private ChoicePayment reading() {
        return choice == null ? null : choice.unpaid(false);
    }


    /** 내역 읽기를 시작한다. 사람이 연 화면이 만료돼 읽으면 그 화면을 본 것으로 둔다({@link #screenSeen}). */
    public PaymentFlow lookingUp(Lookup request) {
        PaymentFlow started = next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, PaymentPhase.LOOKUP, null, false, Objects.requireNonNull(request), 0, resumed, opened, followUpId, deferredOnce, reading()).facts(timeAsked, false);
        return request.entry() == PaymentEntry.OPEN ? started.screenSeen() : started;
    }


    /**
     * 내역을 확인하는 사이 사람이 그 결제 화면을 봤다. 거기서 새로 결제했을 수 있어, 다른 주문이라고 답했지만 같은 줄인지 알 수 없는 줄(금액이나 시각이 보이지 않던 줄)을 더 빼지 않는다.
     */
    public PaymentFlow screenSeen() {
        return answering(answers.checked());
    }


    /** 다시 누르기나 다시 열기를 시작한다. 이 시도에서 다시 하지 못하게 표시한다. */
    public PaymentFlow retrying(PaymentPhase next) {
        if (next != PaymentPhase.RESUBMITTING && next != PaymentPhase.REOPENING) {
            throw new IllegalArgumentException("retry phase");
        }
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, true, next, null, false, null, 0, resumed, opened, followUpId, deferredOnce, choice);
    }


    /** 새 승인 카드를 기다린다. 지금 시도의 승인 줄은 비운다. */
    public PaymentFlow reapproving() {
        return next(kind, scope, orderSince, orderSheet, sheet, null, false, PaymentPhase.REAPPROVING, null, false, null, 0, resumed, opened, followUpId, deferredOnce, choice);
    }


    /** 새 승인 카드의 준비값이 묶음에 붙었다. */
    public PaymentFlow cardAttached() {
        return next(kind, scope, orderSince, orderSheet, sheet, null, false, PaymentPhase.REAPPROVING, null, true, null, 0, resumed, opened, followUpId, deferredOnce, choice);
    }


    /** 새 승인 카드의 승인 줄이 생겼다. 새 시도라 다시 누르기 표시를 비운다. */
    public PaymentFlow attempt(long approvalActionId) {
        return next(kind, scope, orderSince, orderSheet, sheet, approvalActionId, false, phase, null, reapprovalCard, null, 0, resumed, opened, followUpId, deferredOnce, choice);
    }


    /** 새 주문서 넘기기가 생겼다. 새 요약이 있으면 지금 요약을 바꾼다. */
    public PaymentFlow handed(PaymentSheet next) {
        // 넘기기는 결제를 기다리는 상태에서만 열린다. 끝났거나 이미 넘긴 묶음을 다시 넘김으로 되돌리지 않는다
        if (!phase.waiting()) {
            throw new IllegalStateException("not waiting: " + phase);
        }
        return next(kind, scope, orderSince, orderSheet, next == null ? sheet : next, attemptActionId, retried, PaymentPhase.HANDED, null, false, null, 0,
            false, false, followUpId, deferredOnce, choice).facts(timeAsked, false).answering(answers.closed());
    }


    /** 이번 {@code WRAPPING} 에서 팝업 거절 단추를 한 번 더 눌렀다. */
    public PaymentFlow wrapClicked() {
        if (phase != PaymentPhase.WRAPPING) {
            throw new IllegalStateException("not wrapping");
        }
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup,
            wrapClicks + 1, resumed, opened, followUpId, deferredOnce, choice, stoppedAt, confirmedAt).facts(timeAsked, false);
    }


    /** 사람이 넘겨받은 화면을 열었다. */
    public PaymentFlow viewed() {
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup,
            wrapClicks, resumed, true, followUpId, deferredOnce, choice, stoppedAt, confirmedAt).facts(timeAsked, reopenFailed).settled(settlement);
    }


    /** 할 일로 내렸다. 할 일 번호를 적고 "지금 하기" 로 이어 간 표시는 비운다. */
    public PaymentFlow deferred(long todo) {
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, PaymentPhase.DEFERRED, null, false, null, 0,
            false, opened, todo, true, choice);
    }


    /**
     * 할 일의 "지금 하기" 로 내역 읽기부터 이어 간다. 기존 방식은 다시 누르기나 다시 열기 한 번을 새로 세고, 마지막 선택의 재시도 기록은 유지한다. 주문 하한은 그대로다.
     */
    public PaymentFlow resumedLookup(Instant now) {
        var sources = kind == PaymentKind.ORDER_SHEET ? EnumSet.of(PaymentOrderReport.Source.ORDERS)
            : EnumSet.of(PaymentOrderReport.Source.PAYMENTS, PaymentOrderReport.Source.ORDERS);
        // 같은 승인으로 다시 누르지 않으므로 다시 누르기 창은 늘 닫힌 것으로 둔다
        var request = new Lookup(UUID.randomUUID(), sources, PaymentEntry.RESUME, now, false);
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, kind == PaymentKind.LAST_CHOICE && retried, PaymentPhase.LOOKUP, null, false,
            request, 0, true, opened, followUpId, deferredOnce, reading());
    }


    /** "지금 하기" 로 이어 간 시도가 아니라고 둔다. 대화의 "다시 찾기" 가 묶음을 다시 열 때 쓴다. */
    public PaymentFlow notResumed() {
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup,
            wrapClicks, false, opened, followUpId, deferredOnce, choice, stoppedAt, confirmedAt).facts(timeAsked, reopenFailed).settled(settlement);
    }


    /** 할 일 번호를 바꾼다. null 이면 비운다. */
    public PaymentFlow withFollowUp(Long todo) {
        return next(kind, scope, orderSince, orderSheet, sheet, attemptActionId, retried, phase, checkFrom, reapprovalCard, lookup,
            wrapClicks, resumed, opened, todo, deferredOnce, choice, stoppedAt, confirmedAt).facts(timeAsked, reopenFailed).settled(settlement);
    }


    public String write() {
        return JSON.writeValueAsString(this);
    }


    public static PaymentFlow read(String raw) {
        return JSON.readValue(raw, PaymentFlow.class);
    }
}
