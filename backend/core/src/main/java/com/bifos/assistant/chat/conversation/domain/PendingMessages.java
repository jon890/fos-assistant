package com.bifos.assistant.chat.conversation.domain;

import com.bifos.assistant.chat.conversation.domain.type.PendingJudgment;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 한 대화의 대기 줄이다(ADR-048). {@code conversation.pending_messages} 칸 하나가 이 값을 갖는다.
 *
 * <p>값이 바뀌지 않는다. 바꾸는 메서드는 새 값을 돌려준다. 메시지가 없으면 멈춤도 없다. 빈 줄을 저장하지 않으므로 비운
 * 뒤 새로 더한 글은 멈추지 않은 채 들어간다.
 *
 * @param held 참이면 사용자가 「보내기」 를 누를 때까지 자동으로 보내지 않는다
 * @param items 받은 순서다
 */
public record PendingMessages(boolean held, List<PendingMessage> items) {

    /** 쌓인 글을 한 turn 의 본문으로 이을 때 사이에 넣는 빈 줄이다. */
    public static final String SEPARATOR = "\n\n";

    public static final PendingMessages EMPTY = new PendingMessages(false, List.of());


    public PendingMessages {
        items = List.copyOf(items);
        held = held && !items.isEmpty();
    }


    public boolean isEmpty() {
        return items.isEmpty();
    }


    /** 이번에 보낼 글 묶음이 비지 않았다. */
    public boolean sendable() {
        return !nextBatch().isEmpty();
    }


    /**
     * 이번에 보낼 글 묶음이다(mid-turn-message 설계 「대기 글의 판단 상태」 의 「이번에 보낼 글 묶음」). 쓸 계정으로 더 좁히는 것은 {@link #forOneAccount} 다. 멈추지 않은 줄은 줄 전체, 멈춘 줄은 먼저 보낼
     * 글({@link PendingJudgment#SEND_FIRST}, {@link Followed#sendFirst})만이다. 멈춘 다른 글은 사람이 「보내기」 나 「취소」 를 고를 때까지 남는다.
     */
    public List<PendingMessage> nextBatch() {
        if (!held) {
            return items;
        }
        return items.stream().filter(item -> item.judgment() == PendingJudgment.SEND_FIRST || item.followed().sendFirst()).toList();
    }


    /**
     * 이번에 보낼 묶음을 쓸 계정이 같은 글로 좁힌 줄이다(docs/features/admin/usage-daily-quota/design.md 의 "시작 종류"). 이미 시작한 일을 잇는 글이 있으면 그 글부터 줄 순서대로 보내고,
     * 새 글은 다음 turn 으로 남긴다. 잇는 글끼리도 첫 글과 계정이 같은 데까지만 묶는다. 보내기 전에 읽는 값이고 저장하지 않는다.
     *
     * @param accountOf 원래 실행이 돈 계정을 준다. 같은 계정이면 같은 값이다
     */
    public PendingMessages forOneAccount(Function<Long, ?> accountOf) {
        List<PendingMessage> following = nextBatch().stream().filter(item -> item.followed().executionId() != null).toList();
        if (following.isEmpty()) {
            return this;
        }
        Object first = accountOf.apply(following.getFirst().followed().executionId());
        return new PendingMessages(held, following.stream()
            .takeWhile(item -> Objects.equals(first, accountOf.apply(item.followed().executionId())))
            .toList());
    }


    /**
     * 이번에 보낼 글 가운데 가장 먼저 보낸 글의 대기 줄 시각이다. 응답 시간의 시작이다(응답 시간 추이 스펙 DECISION27). 흘려 넣으려다 돌아온 글은
     * {@link #prependCarried} 가 시각을 다시 매기므로 부르는 쪽이 그 메시지의 시각과 비교한다. 보낼 글이 없으면 null 이다.
     */
    public Instant firstSentAt() {
        return nextBatch().stream().map(PendingMessage::createdAt).min(Instant::compareTo).orElse(null);
    }


    /**
     * 끼워 넣기, 판단, 멈춤을 기다리는 글이 있다. 그 답이 올 때까지 다음 turn 을 열지 않는다. 그 사이 위임 결과 turn 이 사용자 글을 앞지르면
     * 안 된다(ADR-048, ADR-20261116 / run-steer, mid-turn-message 설계).
     */
    public boolean blockedBySteering() {
        return items.stream().anyMatch(PendingMessage::holdsTurn);
    }


    /** 도는 답을 멈추는 중인 글이 있다. 답 중에 보낸 「그만해」 글로 멈추는 turn 이다. */
    public boolean stopping() {
        return items.stream().anyMatch(PendingMessage::stopping);
    }


    /** 지금 여는 차례의 실행 번호를 기다리는 글을 뺀 줄이다. 그 글은 줄에 남아 번호가 생긴 뒤 판단을 받는다. */
    public PendingMessages withoutAwaitingRun() {
        return new PendingMessages(held, items.stream().filter(item -> !item.awaitsRun()).toList());
    }


    /** 상한을 세는 글의 수다. 말풍선이 이미 있는 글(ADR-20261116 / run-steer)과 서버가 넣은 글은 세지 않는다. */
    public int countable() {
        return (int)counted().count();
    }


    private Stream<PendingMessage> counted() {
        return items.stream().filter(item -> !item.carried() && !item.followed().serverAdded());
    }


    public Optional<PendingMessage> find(Long id) {
        return items.stream().filter(item -> item.id().equals(id)).findFirst();
    }


    /** 이번에 보낼 묶음에서 말풍선이 이미 있는 글의 메시지 번호다. 줄 순서다. */
    public List<Long> carriedMessageIds() {
        return nextBatch().stream().filter(PendingMessage::carried).map(PendingMessage::messageId).toList();
    }


    /** 이번에 보낼 묶음이 모두 품질 평가의 글인가. 사람의 글이 하나라도 섞이면 하루 한도에 세도록 거짓이다. */
    public boolean evaluation() {
        List<PendingMessage> batch = nextBatch();
        return !batch.isEmpty() && batch.stream().allMatch(PendingMessage::evaluation);
    }


    /** 이번에 보낼 묶음이 모두 이미 시작한 일을 이으면 그 원래 실행들이다. 새 요청이 하나라도 섞이면 비어 있다. */
    public List<Long> followedExecutionIds() {
        List<PendingMessage> batch = nextBatch();
        return batch.stream().allMatch(item -> item.followed().executionId() != null)
            ? batch.stream().map(item -> item.followed().executionId()).distinct().toList()
            : List.of();
    }


    /** 이번에 보낼 묶음에서 새 사용자 메시지가 될 글이다. 말풍선이 없는 글만 {@link #SEPARATOR} 로 잇는다. 없으면 빈 글이다. */
    public String questionText() {
        return joinedNew(nextBatch());
    }


    private static String joinedNew(List<PendingMessage> chosen) {
        return chosen.stream().filter(item -> !item.carried()).map(PendingMessage::content).collect(Collectors.joining(SEPARATOR));
    }


    /**
     * {@link #questionText()} 에 들어간 글마다의 경계다. 줄 순서다. 그런 글이 없으면 null 이다.
     *
     * <p>글이 하나여도 낸다. 화면이 보낸 시각을 보인다(instant-bubble 스펙 DECISION20). 판단을 거쳐 다음 차례로 가는 글은 조각에 한 줄을 단다
     * (mid-turn-message 설계 「다음 차례의 질문 행 조각」). 사용자가 쓴 말풍선이 함께 가면 새 부탁이라고 적는다. 카드가 온 실행은
     * 그대로 남겨 바깥 서비스를 보기만 할지 정하는 데 쓴다.
     */
    public SentParts questionParts() {
        boolean carried = !carriedMessageIds().isEmpty();
        List<SentParts.Part> parts = nextBatch().stream()
            .filter(item -> !item.carried())
            .map(item -> new SentParts.Part(
                item.id(), item.content().length(), item.createdAt(), item.replyMessageId(), item.resume(), lineOf(item.judgment()),
                item.source().card(), item.source().button(), item.originExecutionId(), item.askMessageId()))
            .toList();
        if (parts.isEmpty()) {
            return null;
        }
        SentParts sent = new SentParts(parts);
        return carried ? sent.asNewRequest() : sent;
    }


    public String planEditSection() {
        List<PendingMessage> batch = nextBatch();
        StringBuilder section = new StringBuilder();
        for (int index = 0; index < batch.size(); index++) {
            String heading = batch.size() == 1 ? "" : " (보낸 글 " + (index + 1) + ")";
            section.append(batch.get(index).planEdit().section(heading));
        }
        return section.toString();
    }


    /** 질문 행 조각에 달 한 줄이다. 판단을 거쳐 넘긴 글은 「답이 끝나서 이어서 할게요」, 멈춘 뒤 먼저 보낸 글은 「멈췄어요」 다. */
    private static SteerState lineOf(PendingJudgment judgment) {
        if (judgment == PendingJudgment.CARRY) {
            return SteerState.CARRIED_OVER;
        }
        return judgment == PendingJudgment.SEND_FIRST ? SteerState.STOPPED : null;
    }


    /** 줄 전체의 번호다. */
    public List<Long> ids() {
        return items.stream().map(PendingMessage::id).toList();
    }


    /** 이번에 보낼 묶음의 번호다. 보낸 뒤 줄에서 빼는 것도 이 번호만이다. 멈춘 다른 글이 함께 들어갔다가 나중에 다시 들어가지 않는다. */
    public List<Long> batchIds() {
        return nextBatch().stream().map(PendingMessage::id).toList();
    }


    /** 이번에 보낼 묶음의 글을 받은 순서대로 {@link #SEPARATOR} 로 잇는다. */
    public String merged() {
        return nextBatch().stream().map(PendingMessage::content).collect(Collectors.joining(SEPARATOR));
    }


    /**
     * 새 사용자 메시지가 될 글을 이은 것에 {@code added} 를 더 이었을 때의 길이다. 말풍선이 이미 있는 글과 서버가 넣은 글은 세지 않는다.
     *
     * <p>{@code added} 가 null 이면 지금 글만 센다. 셀 글이 없으면 사이에 넣을 것이 없어 {@code added} 의 길이만 센다.
     */
    public int mergedLength(String added) {
        int length = joinedNew(counted().toList()).length();
        if (added == null) {
            return length;
        }
        if (countable() > 0) {
            length += SEPARATOR.length();
        }
        return length + added.length();
    }


    /**
     * 글 하나를 끝에 더한다. 멈춘 줄에 더하면 그 글도 멈춘 채로 들어간다.
     *
     * <p>번호는 줄의 가장 큰 번호보다 크고 받은 시각의 마이크로초 이상이다. 줄이 비면 번호를 기억하지 않으므로, 시각을 넣어 이미
     * 보낸 글의 번호를 새 글이 다시 받지 않게 한다. 보낸 글의 번호로 늦게 온 취소가 새 글을 지우면 안 된다.
     */
    public PendingMessages append(String content, Instant now) {
        return append(content, now, null);
    }


    /** {@link #append(String, Instant)} 와 같고, 글이 가리킨 메시지 번호를 함께 둔다. 없으면 null 이다. */
    public PendingMessages append(String content, Instant now, Long replyMessageId) {
        return append(content, now, replyMessageId, null);
    }


    /** {@link #append(String, Instant, Long)} 와 같고, 아침 브리핑의 [이어 하기] 로 보낸 글이면 그 브리핑 답과 항목을 함께 둔다. */
    public PendingMessages append(String content, Instant now, Long replyMessageId, ResumeRef resume) {
        return append(content, now, replyMessageId, resume, PlanEdit.NONE);
    }


    public PendingMessages append(String content, Instant now, Long replyMessageId, ResumeRef resume, PlanEdit planEdit) {
        return append(content, now, replyMessageId, resume, planEdit, TextSource.PERSON, null, false, Followed.NONE);
    }


    /** {@link #append(String, Instant, Long, ResumeRef, PlanEdit)} 와 같고, 글을 누가 만들었는지와 카드 글이 온 실행, 품질 평가의 글인지 함께 둔다. */
    public PendingMessages append(String content, Instant now, Long replyMessageId, ResumeRef resume, PlanEdit planEdit,
        TextSource source, Long originExecutionId, boolean evaluation) {
        return append(content, now, replyMessageId, resume, planEdit, source, originExecutionId, evaluation, Followed.NONE);
    }


    /** 위와 같고, 이미 시작한 일을 잇는 글인지와 서버가 넣은 글인지를 함께 둔다. */
    public PendingMessages append(String content, Instant now, Long replyMessageId, ResumeRef resume, PlanEdit planEdit,
        TextSource source, Long originExecutionId, boolean evaluation, Followed followed) {
        List<PendingMessage> next = new ArrayList<>(items);
        PendingMessage added = new PendingMessage(nextId(now), content, now, null, false, replyMessageId, resume, planEdit).withSource(source, originExecutionId)
            .withFollowed(followed);
        next.add(evaluation ? added.asEvaluation() : added);
        return new PendingMessages(held, next);
    }


    /**
     * 말풍선이 이미 있는 글들을 줄 앞에 받은 순서대로 넣는다(ADR-20261116 / run-steer). 멈춤은 그대로 둔다.
     *
     * <p>번호는 줄의 가장 큰 번호와 받은 시각의 마이크로초보다 크게 차례로 준다. 앞에 넣어도 번호가 겹치지 않는다.
     */
    public PendingMessages prependCarried(List<Carried> carried, Instant now) {
        long id = nextId(now);
        List<PendingMessage> front = new ArrayList<>();
        for (Carried item : carried) {
            PendingMessage returned = new PendingMessage(id++, item.content(), now, item.messageId(), false);
            front.add(item.evaluation() ? returned.asEvaluation() : returned);
        }
        front.addAll(items);
        return new PendingMessages(held, front);
    }


    /** 그 글의 「끼우는 중」 표시를 바꾼다. 없는 번호면 그대로다. */
    public PendingMessages withSteering(Long id, boolean value) {
        return new PendingMessages(
            held, items.stream().map(item -> item.id().equals(id) ? item.withSteering(value) : item).toList());
    }


    /**
     * 「지금 반영」 으로 {@code root} 의 답에 끼우는 중으로 바꾼다. 그 답을 멈추지 못한 순수한 중지 글이면 그 사실을 남긴다. 없는 번호면 그대로다.
     */
    public PendingMessages steeringAgain(Long id, Long root) {
        return find(id)
            .map(item -> item.failedStopOf(root)
                ? withJudgment(id, null, root, item.judgedSince()).withSteering(id, true)
                : withJudgment(id, null, null, null).withSteering(id, true))
            .orElse(this);
    }


    /** 그 글의 판단 상태와 그 turn, 시각을 바꾼다. 없는 번호면 그대로다. */
    public PendingMessages withJudgment(Long id, PendingJudgment judgment, Long executionId, Instant since) {
        return new PendingMessages(
            held, items.stream().map(item -> item.id().equals(id) ? item.withJudgment(judgment, executionId, since) : item).toList());
    }


    /** 처음 판단을 맡길 때만 글을 받은 시점의 제출 상태를 적는다. */
    public PendingMessages withJudgment(Long id, PendingJudgment judgment, Long executionId, Instant since, boolean beforeRun) {
        return new PendingMessages(
            held, items.stream().map(item -> item.id().equals(id) ? item.withJudgment(judgment, executionId, since, beforeRun) : item).toList());
    }


    /** 그 글을 자동으로 보내지 않는 보통 글로 두고 멈춘 앞 질문의 실행 번호를 남긴다. 없는 번호면 그대로다. */
    public PendingMessages keepingStoppedQuestion(Long id, Long executionId, boolean direct) {
        return new PendingMessages(
            held, items.stream().map(item -> item.id().equals(id) ? item.keepingStoppedQuestion(executionId, direct) : item).toList());
    }


    public PendingMessages stoppingThenSend(Long id, Long executionId, Instant since, boolean direct) {
        return new PendingMessages(
            held, items.stream().map(item -> item.id().equals(id) ? item.stoppingThenSend(executionId, since, direct) : item).toList());
    }


    private long nextId(Instant now) {
        long max = items.stream().mapToLong(PendingMessage::id).max().orElse(0L);
        long fromClock = ChronoUnit.MICROS.between(Instant.EPOCH, now);
        return Math.max(max + 1, fromClock);
    }


    /**
     * 줄 앞에 되돌릴 말풍선 글이다.
     *
     * @param evaluation 품질 평가의 실행에 끼웠던 글이다. 다음 turn 도 평가로 돈다
     */
    public record Carried(Long messageId, String content, boolean evaluation) {
    }


    public PendingMessages withHeld(boolean value) {
        return new PendingMessages(value, items);
    }


    /** {@code ids} 의 글에서 멈춘 줄에서도 먼저 보낸다는 표시를 지운다. 다른 멈춘 글처럼 「보내기」 를 기다린다. */
    public PendingMessages withoutSendFirst(Collection<Long> ids) {
        return new PendingMessages(held,
            items.stream().map(item -> ids.contains(item.id()) ? item.withFollowed(item.followed().waiting()) : item).toList());
    }


    /** {@code ids} 의 글을 뺀다. 멈춤은 그대로 둔다. */
    public PendingMessages without(Collection<Long> ids) {
        return new PendingMessages(held, items.stream().filter(item -> !ids.contains(item.id())).toList());
    }


    public boolean containsAll(Collection<Long> ids) {
        return ids().containsAll(ids);
    }


    public boolean containsAny(Collection<Long> ids) {
        return items.stream().anyMatch(item -> ids.contains(item.id()));
    }
}
