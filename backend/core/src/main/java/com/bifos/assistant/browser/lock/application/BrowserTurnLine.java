package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.lock.application.dto.HumanCard;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.lock.application.dto.BrowserHeldBy;
import com.bifos.assistant.browser.lock.application.dto.BrowserTurnHold;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * {@link BrowserTurns} 가 브라우저 자리마다 두는 차례 줄이다. 모든 칸과 메서드는 그 사람의 {@link BrowserSeatLines} 를 잠그고 쓴다. 차례를 주는 순서는 맡아 둔 자리, 기다리는 비서
 * 일이다(docs/features/browser/browser-lock/design.md 의 「차례 줄의 바뀜」).
 */
final class BrowserTurnLine {
    /** 이 사람의 모든 줄이다. 줄마다 따로 잠그지 않고 이것을 잠근다 */
    final BrowserSeatLines seats;
    /** 이 줄이 맡은 자리의 번호다 */
    final int seatNo;
    BrowserTurnHolder holder;
    /** 차례를 기다리는 열쇠다. 먼저 선 순서다 */
    final LinkedHashSet<String> waiting = new LinkedHashSet<>();
    /** 차례가 아니면 멈췄다가 차례가 오면 다시 실행하는 열쇠다 */
    final Set<String> parking = new HashSet<>();
    /** 그 가운데 막힌 뒤 브라우저 호출이 통과한 적이 없는 열쇠다 */
    final Set<String> blocked = new HashSet<>();
    /** 기다리는 승인한 실행이다. 맡아 둔 자리 다음, 기다리는 비서 일보다 앞이다(스펙 DECISION28) */
    final LinkedHashSet<String> approvals = new LinkedHashSet<>();
    /** 열쇠마다 처음 기다리기 시작한 시각이다. 기다림 상한을 센다. 사람 차지 동안에도 멈추지 않는다(스펙 DECISION33) */
    final Map<String, Instant> since = new HashMap<>();
    /** 너무 오래 기다려 포기한 열쇠다. 그 일의 뒤 청하기는 {@code GAVE_UP} 이다 */
    final Set<String> gaveUp = new HashSet<>();
    /** 맡아 둔 자리다. 사람 차지 때문에 브라우저를 놓은 일이고, 맡은 순서다 */
    final LinkedHashMap<String, BrowserSeatCause> reserved = new LinkedHashMap<>();
    /** 이어 가는 길로 카드를 닫는 중이라 표시한 열쇠다. 표시한 자리는 카드 상태와 상관없이 지킨다 */
    final Map<String, ResumeMark> resuming = new HashMap<>();
    /**
     * 끝나면 자리를 돌려줄 열쇠다. 칸의 이름은 자리를 받아 쓰는 같은 대화의 답이고, 값은 그 답이 끝나기를 기다리며 {@link BrowserTurnHold.Kind#DEFERRED} 표로 붙잡은 카드의 일이다.
     * 쥔 쪽이 아니라 줄에 적는다. 그 답이 사람이나 승인 카드에 밀려 맡아 둔 자리로 옮겨져도 남아야 하기 때문이다.
     */
    private final Map<String, SeatReturn> returns = new HashMap<>();
    /** 열쇠마다 청할 때 받은 대화 번호다. 맡아 둔 자리를 같은 대화의 새 turn 이 받는다 */
    final Map<String, Long> conversations = new HashMap<>();
    /** 열쇠마다 마지막으로 청하거나 손댄 차례 번호다 */
    final Map<String, Long> touched = new HashMap<>();
    final Map<String, Instant> heldSince = new HashMap<>();
    final Map<String, Instant> reservedSince = new HashMap<>();
    final Map<String, String> approvalOrigins = new HashMap<>();
    Instant lastHumanInput;
    boolean passing;
    /** 끝난 일의 창을 정리할 때까지 새 차례를 주지 않는다. */
    boolean cleanupPending;
    long changes;
    /** 줄에 있는 동안 이 자리를 받은 적 있는 열쇠다. 다른 줄로 옮기지 않는다 */
    private final Set<String> received = new HashSet<>();
    /** 이 자리를 마지막으로 받은 열쇠다. 줄에서 빠진 뒤 다시 와도 다른 일이 받기 전이면 탭이 남아 있는 이 자리로 돌아온다 */
    private String lastReceived;
    /** 브라우저를 켤 자리가 없어 맨 앞에서 기다리는 일이다. 서버가 켤 때까지 이 줄의 다른 일도 받지 못한다 */
    private String roomless;
    /** DB 에 적은 이 자리의 주인이다 */
    private String recorded;
    /** 마지막으로 준 붙잡음 표의 번호다 */
    private long lastHold;


    BrowserTurnLine(BrowserSeatLines seats, int seatNo) {
        this.seats = seats;
        this.seatNo = seatNo;
    }


    /** 기다리는 쪽을 깨운다. */
    void wake() {
        seats.wake();
    }


    /** 그 열쇠에 자리를 준다. */
    private void grant(BrowserTurnHolder next) {
        holder = next;
        received.add(next.key);
        // 승인한 실행은 그 승인을 낸 일의 자리를 잠깐 쓴다. 자리의 주인은 그대로다
        lastReceived = approvalOrigins.getOrDefault(next.key, next.key);
    }


    /** 서버가 다시 뜨기 전에 이 자리를 마지막으로 받은 일을 되살린다. */
    void restore(String key) {
        lastReceived = key;
        recorded = key;
    }


    /** 이 자리의 주인이 DB 에 적은 뒤로 바뀌었으면 그 일이고, 적은 것으로 표시한다. 승인한 실행이 쥐었으면 그 승인을 낸 일이 주인이다. */
    Optional<String> takeUnrecordedOwner() {
        if (lastReceived == null || lastReceived.equals(recorded)) {
            return Optional.empty();
        }
        recorded = lastReceived;
        return Optional.of(lastReceived);
    }


    /** 적지 못했다. 다음에 다시 적는다. */
    void forgetRecorded() {
        recorded = null;
    }


    /** 줄에서 빠졌어도 이 자리로 돌아올 열쇠인가. */
    boolean remembers(String key) {
        return key.equals(lastReceived) || gaveUp.contains(key);
    }


    /** 새 일이 바로 받을 수 있는 자리인가. */
    boolean free() {
        return idle() && waiting.isEmpty();
    }


    /** 아무도 쥐거나 맡아 두지 않아 기다리는 일이 곧 받을 자리인가. 끝난 일의 창을 정리하는 중이어도 곧 빈다. */
    boolean idle() {
        return holder == null && !passing && !cleanupPending && reserved.isEmpty() && approvals.isEmpty() && !full();
    }


    /** 이 자리의 브라우저를 켤 자리가 없는가. 기다리던 일이 줄에서 빠졌으면 다음 일이 직접 켜 본다. */
    boolean full() {
        if (roomless != null && !waiting.contains(roomless)) {
            roomless = null;
        }
        return roomless != null;
    }


    /** 켤 자리를 기다리는 일과 그 일이 처음 줄에 선 시각이다. */
    Optional<Map.Entry<String, Instant>> roomWait() {
        return full() ? Optional.of(Map.entry(roomless, since.getOrDefault(roomless, Instant.MIN))) : Optional.empty();
    }


    /**
     * 차례를 받았지만 브라우저를 켤 자리가 없는 일을 줄의 맨 앞으로 돌려보낸다. 기다린 시간은 처음 줄에 선 때부터 이어 센다.
     *
     * @return 그 일이 차례를 쥐고 있지 않았으면 거짓
     */
    boolean awaitRoom(String key, Instant now) {
        if (!holds(key)) {
            return false;
        }
        Instant from = holder.waitedSince;
        holder = null;
        toFront(key);
        since.put(key, from == null ? now : from);
        if (parking.contains(key)) {
            blocked.add(key);
        }
        roomless = key;
        return true;
    }


    /** 서버가 그 일의 브라우저를 켰거나, 자리가 아닌 까닭으로 켜지 못했다. 차례를 주어 그 일이 이어 가거나 까닭을 직접 받게 한다. */
    void roomFound(String key) {
        if (key.equals(roomless)) {
            roomless = null;
        }
    }


    /** 그 대화의 앞 답이 쥐었거나 맡아 둔 자리인가. 같은 대화의 새 답은 그 화면을 이어 쓴다. 하위 작업의 자리는 대화 번호가 같아도 아니다. */
    boolean keepsSeatOf(Long conversationId) {
        return conversationId != null && Stream.concat(reserved.keySet().stream(), Stream.ofNullable(holder).map(held -> held.key))
            .anyMatch(key -> !parking.contains(key) && conversationId.equals(conversations.get(key)));
    }


    /** 자리를 받은 적 없는 기다리는 일이다. 빈 자리가 있으면 어느 줄로든 옮길 수 있다. 같은 대화의 앞 답이 이 자리를 맡아 두었으면 옮기지 않는다. */
    Stream<String> newcomers() {
        return waiting.stream().filter(key -> !received.contains(key) && !key.equals(lastReceived) && !resuming.containsKey(key) && !returnsTo(key)
            && (parking.contains(key) || !keepsSeatOf(conversations.get(key))));
    }


    /** 다른 줄에서 기다리던 새 일을 이 줄의 맨 앞에 세운다. 처음 기다린 때와 막혔다는 표시를 함께 옮긴다. 붙잡힌 시간은 앞 줄의 자리를 센 것이라 옮기지 않는다. */
    void takeFrom(BrowserTurnLine from, String key) {
        from.waiting.remove(key);
        toFront(key);
        if (from.parking.remove(key)) {
            parking.add(key);
        }
        if (from.blocked.remove(key)) {
            blocked.add(key);
        }
        Optional.ofNullable(from.since.get(key)).ifPresent(at -> since.put(key, at));
        remember(key, from.conversations.get(key));
        touch(key);
        from.touch(key);
        from.forget(key);
    }


    /**
     * 그 열쇠를 줄의 모든 칸에서 뺀다. 쓰던 자리를 뺐으면 끝난 일의 창을 정리할 때까지 새 차례를 주지 않도록 표시한다.
     *
     * @return 쓰던 자리를 뺐으면 참
     */
    boolean leave(String key) {
        boolean used = holds(key) && holder.used;
        if (holds(key)) {
            holder = null;
        }
        reserved.remove(key);
        reservedSince.remove(key);
        resuming.remove(key);
        waiting.remove(key);
        parking.remove(key);
        blocked.remove(key);
        approvals.remove(key);
        gaveUp.remove(key);
        touch(key);
        forget(key);
        if (used) {
            cleanupPending = true;
        }
        return used;
    }


    /** 그 열쇠에 손댄 차례 번호를 적는다. 훑기가 묻는 동안 손댄 열쇠의 답을 버리는 데 쓴다. */
    void touch(String key) {
        touched.put(key, ++changes);
    }


    /**
     * 그 열쇠가 차례를 받아 이어 가기를 기다리는 표시와 받을 때까지만 붙잡은 표({@link BrowserTurnHold#untilUsed})를 푼다. 이어 갈 실행을 보내는 쪽이 놓을 표가 남아 있으면 그
     * 표를 놓거나 자리를 넘길 때까지 둔다. 그 열쇠가 받을 때 저절로 풀리는 것은 {@link BrowserTurnHold.Kind#UNTIL_USED} 하나다. {@code RESUMING} 과 {@code DEFERRED} 는 이어 가는 실행이
     * 같은 열쇠로 받더라도 붙잡은 쪽이 놓아야 풀린다.
     */
    void clearOnGrant(String key) {
        resuming.computeIfPresent(key, (unused, mark) -> mark.without(BrowserTurnHold::untilUsed));
    }


    /**
     * 붙잡힌 일이 아직 돌면 붙잡은 시각을 지금으로 옮긴다. 이어 갈 실행은 그 일이 끝나야 열리므로 {@code resume-hold} 를 끝난 뒤부터 센다. 놓아
     * 줄 쪽이 없는 표({@link BrowserTurnHold#untilUsed})만 있으면 옮기지 않는다. 붙잡은 때부터 그 시간 안에 브라우저를 받지 않으면 놓는다.
     *
     * <p>대화의 답이 끝나기를 기다리는 표({@link BrowserTurnHold#deferred})는 시간으로 풀지 않는다. 붙잡은 쪽이 놓을 때까지 시각을 계속 옮긴다.
     */
    void keepHeldWhileActive(Map<String, HolderState> states, Instant now) {
        resuming.replaceAll((key, mark) -> mark.deferred() || mark.holds().stream().anyMatch(hold -> !hold.untilUsed()) && states.get(key) == HolderState.ACTIVE ? new ResumeMark(now, mark.holds()) : mark);
    }


    /** 이어 갈 실행을 보내는 쪽이 그 열쇠를 붙잡는다. 두 길이 함께 붙잡을 수 있어 붙잡을 때마다 다른 표를 준다. */
    BrowserTurnHold holdForResume(String key, BrowserTurnHold.Kind kind, Instant now) {
        BrowserTurnHold hold = new BrowserTurnHold(key, ++lastHold, kind);
        ResumeMark mark = resuming.get(key);
        Set<BrowserTurnHold> holds = mark == null ? new HashSet<>() : new HashSet<>(mark.holds());
        holds.add(hold);
        resuming.put(key, new ResumeMark(now, Set.copyOf(holds)));
        return hold;
    }


    /**
     * 붙잡은 쪽이 자기 표만 지운다. 다른 쪽이 붙잡고 있으면 표시는 남는다. 붙잡은 뒤 표시가 통째로 사라졌으면(자리를 넘김, 시간이 지남) 그 뒤 다른 쪽이
     * 새로 붙잡았어도 건드리지 않는다.
     */
    void releaseResume(BrowserTurnHold hold) {
        resuming.computeIfPresent(hold.key(), (unused, mark) -> mark.holds().contains(hold) ? mark.without(hold::equals) : mark);
    }


    /** 청할 때 받은 대화 번호를 적는다. */
    void remember(String key, Long conversationId) {
        if (conversationId != null) {
            conversations.put(key, conversationId);
        }
    }


    /** 훑을 때 저장소에 현재 상태를 물을 열쇠를 복사한다. */
    Set<String> keysToRefresh() {
        Set<String> keys = new LinkedHashSet<>();
        if (holder != null) {
            keys.add(holder.key);
        }
        keys.addAll(waiting);
        keys.addAll(parking);
        keys.addAll(reserved.keySet());
        keys.addAll(approvals);
        keys.addAll(gaveUp);
        returns.values().stream().filter(SeatReturn::started).map(SeatReturn::key).forEach(keys::add);
        return keys;
    }


    /** 기다리는 줄에서 빠질 상태인가. 끝났거나, 사람의 다른 손을 기다리며 멈췄다. */
    static boolean leaves(HolderState state) {
        return state == HolderState.HOLDING || state == HolderState.GONE || state == HolderState.PARKED || state == HolderState.IDLE;
    }


    boolean holds(String key) {
        return holder != null && holder.key.equals(key);
    }


    /** 자리를 쓰는 답이 끝나면 그 열쇠가 자리를 돌려받는가. */
    private boolean returnsTo(String key) {
        return returns.values().stream().anyMatch(back -> back.key().equals(key));
    }


    /** 자리를 돌려받을 실행이 더는 돌지 않거나 자리를 직접 받았으면 돌려줄 것이 없다. 남겨 두면 끝난 실행이 자리를 다시 쥐어 다른 일이 기다린다. */
    void dropReturns(Predicate<String> settled) {
        returns.values().removeIf(back -> back.started() && settled.test(back.key()));
    }


    /** 그 답이 돌려줄 자리를 꺼낸다. 이어 가기를 이미 그만둬 표를 놓았으면 돌려줄 것이 없다. */
    private Optional<SeatReturn> takeReturn(String answer) {
        return Optional.ofNullable(returns.remove(answer)).filter(back -> back.started() || resuming.containsKey(back.key()));
    }


    /**
     * 쥔 쪽이 끝나 차례를 놓는다. 카드의 이어 가기가 같은 대화의 답이 끝나기를 기다리던 자리였으면 줄의 다음 일에 주지 않고 돌려준다. 이어 갈 실행이 이미 생겼으면 그
     * 실행이 바로 쥐고, 아직이면 실행이 생길 때까지 맡아 둔 자리로 둔다.
     */
    void releaseHolder(Instant now) {
        Optional<SeatReturn> back = takeReturn(holder.key);
        holder = null;
        back.ifPresent(seat -> {
            waiting.remove(seat.key());
            if (!seat.started()) {
                grant(BrowserTurnHolder.seat(seat.key(), BrowserSeatCause.HANDED, conversations.get(seat.key()), now));
                return;
            }
            since.remove(seat.key());
            grant(new BrowserTurnHolder(seat.key(), now));
            holder.inherited = true;
        });
    }


    /** 맡아 둔 자리의 일이 끝나거나 포기해 자리에서 뺀다. 돌려줄 자리였으면 카드를 이어 가는 일이 그 순서를 그대로 받는다. */
    void dropReserved(Predicate<String> ended) {
        LinkedHashMap<String, BrowserSeatCause> order = new LinkedHashMap<>();
        reserved.forEach((key, cause) -> {
            if (!ended.test(key)) {
                order.put(key, cause);
                return;
            }
            takeReturn(key).ifPresent(seat -> {
                waiting.remove(seat.key());
                order.putIfAbsent(seat.key(), BrowserSeatCause.DISPLACED);
            });
        });
        reserved.clear();
        reserved.putAll(order);
    }


    /** 그 자리에서 이어 갈 답이 같은 대화의 답이 끝나기를 기다리면, 자리를 받은 답이 끝난 뒤 돌려받을 열쇠로 적는다. */
    private void giveBackLater(String owner) {
        ResumeMark mark = resuming.get(owner);
        if (mark != null && mark.deferred() && !holder.key.equals(owner)) {
            returns.put(holder.key, new SeatReturn(owner, false));
        }
    }


    /** 그 열쇠가 줄의 어느 칸에든 남았는가. */
    boolean inLine(String key) {
        return holds(key) || returnsTo(key) || waiting.contains(key) || parking.contains(key) || blocked.contains(key) || reserved.containsKey(key)
            || approvals.contains(key);
    }


    /** 사람 차지 동안 쥔 쪽을 맡아 둔 자리로 옮긴다. 받을 열쇠를 기다리던 자리면 맨 앞으로 되돌린다. */
    void reserveHolder(BrowserSeatCause reason) {
        if (holder == null) {
            return;
        }
        String key = holder.key;
        BrowserSeatCause kept = holder.seat ? holder.reason : reason;
        holder = null;
        if (reserved.containsKey(key)) {
            return;
        }
        LinkedHashMap<String, BrowserSeatCause> rest = new LinkedHashMap<>(reserved);
        reserved.clear();
        reserved.put(key, kept);
        reserved.putAll(rest);
    }


    /** 쥔 쪽을 답을 기다리는 자리로 옮긴다. 카드에서 돌아온 자리여도 까닭을 바꿔, 답할 때까지 지킨다. */
    void holdForAnswer(Instant now) {
        String key = holder.key;
        holder.seat = false;
        reserveHolder(BrowserSeatCause.PENDING);
        reservedSince.putIfAbsent(key, now);
    }


    /**
     * 맡아 둔 자리마다 사람 차지를 만든 카드가 그 일의 것인지 다시 적는다. 남의 카드에 밀린 일을 {@code HANDED} 로 두면 마칠 카드가 없는데도 끝내 이어 가지
     * 못한다. 같은 대화의 앞 답이 띄운 카드({@code EARLIER_CARD})면 짧게 끝낸다. 기다리면 도는 답 때문에 사람이 카드를 마쳐도 그 대화가 이어 가지 못한다. 승인한 실행은 그 승인을 낸 일의 카드도 자기 카드로 본다. 확인을 기다리는 자리({@code PENDING})는 그대로 둔다.
     */
    void settleCauses(Set<HumanCard> cards) {
        reserved.replaceAll((key, cause) -> cause == BrowserSeatCause.PENDING ? cause : causeOf(key, cards));
    }


    private BrowserSeatCause causeOf(String key, Set<HumanCard> cards) {
        if (cards.stream().anyMatch(card -> card.work().equals(key) || card.work().equals(approvalOrigins.get(key)))) {
            return BrowserSeatCause.HANDED;
        }
        // 하위 작업은 대화 번호가 같아도 따로 이어 가므로 대화의 답끼리만 본다
        Long conversation = parking.contains(key) ? null : conversations.get(key);
        return conversation != null && cards.stream().anyMatch(card -> conversation.equals(card.answerConversationId()))
            ? BrowserSeatCause.EARLIER_CARD : BrowserSeatCause.DISPLACED;
    }


    /** 짧게 끝내게 할 자리(제가 띄운 카드나 같은 대화의 앞 카드)가 있는가. 그동안 다른 일은 붙잡힌 것으로 답한다. */
    private boolean handedSeat() {
        return reserved.containsValue(BrowserSeatCause.HANDED) || reserved.containsValue(BrowserSeatCause.EARLIER_CARD);
    }


    /** 카드를 띄운 일의 자리를 맡는다. 그 카드에 밀린 자리만 있으면 그 앞에 둔다. 사람이 방금 만진 화면을 카드를 띄운 일이 먼저 이어 가게 한다. */
    void reserveCard(String key, Long conversationId) {
        if (passing || holder != null || reserved.containsKey(key) || reserved.values().stream().anyMatch(cause -> cause != BrowserSeatCause.DISPLACED)) {
            return;
        }
        reserved.putFirst(key, BrowserSeatCause.HANDED);
        remember(key, conversationId);
    }


    /** 사람 차지 동안의 답이다. 맡아 둔 열쇠면 그 까닭이고, 아니면 기다리는 줄에 선다. 앞에 선 수는 세지 않는다. */
    BrowserTurnAnswer whileHuman(String key, Instant now) {
        if (gaveUp.contains(key)) {
            return BrowserTurnAnswer.refused(BrowserTurnReason.GAVE_UP, 0);
        }
        BrowserSeatCause reason = reserved.get(key);
        if (reason != null) {
            if (reason == BrowserSeatCause.DISPLACED) {
                since.putIfAbsent(key, now);
            }
            return BrowserTurnAnswer.refused(reason.answer, 0);
        }
        waiting.add(key);
        since.putIfAbsent(key, now);
        return handedSeat() ? held(reserved.firstEntry().getKey()) : BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0);
    }


    /**
     * 승인한 실행이 차례를 청한다. 쥔 쪽이 없으면 받고, 아니면 승인 줄에 선다. 사람 차지 동안에도 줄에 남는다(스펙 DECISION33).
     *
     * @param human 사람 차지 동안인가
     */
    BrowserTurnAnswer peekApproval(String key, boolean human, Instant now) {
        if (gaveUp.contains(key)) {
            return BrowserTurnAnswer.refused(BrowserTurnReason.GAVE_UP, 0);
        }
        // 맡아 둔 자리와 앞에 선 승인이 없을 때만 바로 받는다. 그 밖에는 줄에 서고 차례를 주는 순서를 따른다
        boolean first = approvals.isEmpty() || approvals.getFirst().equals(key);
        if (!human && !passing && !cleanupPending && holder == null && reserved.isEmpty() && first) {
            approvals.remove(key);
            grant(new BrowserTurnHolder(key, now));
        }
        if (!human && !passing && !cleanupPending && holder == null && !reserved.isEmpty()) {
            String owner = reserved.firstEntry().getKey();
            if (reserved.get(owner) == BrowserSeatCause.PENDING) {
                if (!owner.equals(approvalOrigins.get(key))) {
                    approvals.add(key);
                    since.putIfAbsent(key, now);
                    return held(owner);
                }
                approvals.remove(key);
                grant(new BrowserTurnHolder(key, now));
                holder.inherited = true;
            }
        }
        if (holds(key)) {
            holder.seat = false;
            since.remove(key);
            return BrowserTurnAnswer.GRANTED;
        }
        approvals.add(key);
        since.putIfAbsent(key, now);
        if (human) {
            if (handedSeat()) {
                return held(reserved.firstEntry().getKey());
            }
            return BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0);
        }
        return BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, new ArrayList<>(approvals).indexOf(key) + 1);
    }


    /** 너무 오래 기다린 열쇠를 줄에서 빼고 포기한 것으로 적는다. 쥔 쪽이면 놓는다. */
    void giveUp(String key, Instant now) {
        if (holds(key)) {
            releaseHolder(now);
        }
        if (reserved.get(key) == BrowserSeatCause.DISPLACED) {
            dropReserved(key::equals);
        }
        waiting.remove(key);
        approvals.remove(key);
        parking.remove(key);
        blocked.remove(key);
        since.remove(key);
        heldSince.remove(key);
        gaveUp.add(key);
    }


    /**
     * 쥔 쪽이 비었으면 다음에 차례를 준다. 맡아 둔 자리가 먼저이고 그다음 기다리는 줄이다. 맡아 둔 자리는 받을 열쇠가 올 때까지 그 자리 자체가 쥔 쪽이다.
     *
     * @return 차례를 받은 열쇠. 사건은 잠금 밖에서 낸다
     */
    Optional<String> promote(Instant now) {
        if (holder != null || passing || cleanupPending) {
            return Optional.empty();
        }
        if (!reserved.isEmpty()) {
            Map.Entry<String, BrowserSeatCause> first = reserved.entrySet().iterator().next();
            if (first.getValue() == BrowserSeatCause.PENDING) {
                Optional<String> own = approvals.stream().filter(key -> first.getKey().equals(approvalOrigins.get(key))).findFirst();
                own.ifPresent(key -> {
                    approvals.remove(key);
                    heldSince.remove(key);
                    since.remove(key);
                    grant(new BrowserTurnHolder(key, now));
                    holder.inherited = true;
                });
                return own;
            }
            reserved.remove(first.getKey());
            waiting.remove(first.getKey());
            grant(BrowserTurnHolder.seat(first.getKey(), first.getValue(), conversations.get(first.getKey()), now));
            return Optional.of(first.getKey());
        }
        if (approvals.isEmpty() && full()) {
            return Optional.empty();
        }
        if (approvals.isEmpty()) {
            seats.bringOldest(this);
        }
        LinkedHashSet<String> next = approvals.isEmpty() ? waiting : approvals;
        if (next.isEmpty()) {
            return Optional.empty();
        }
        String key = next.removeFirst();
        Instant from = since.remove(key);
        grant(new BrowserTurnHolder(key, now));
        holder.waitedSince = from;
        return Optional.of(key);
    }


    /**
     * 그 열쇠가 지금 써도 되는지 보고, 아니면 줄에 세운다. 받을 열쇠를 기다리는 맡아 둔 자리는 같은 열쇠나 같은 대화의 새 turn 이 받는다. 하위 작업은 원 대화와
     * 같은 대화 번호로 돌므로 대화 번호로 받는 것은 대화의 답 자리를 대화의 답이 받을 때뿐이다. 하위 작업의 자리는 같은 열쇠나 {@code handOver} 로만 받는다.
     */
    BrowserTurnAnswer peek(String key, Long conversationId, Instant now) {
        if (gaveUp.contains(key)) {
            return BrowserTurnAnswer.refused(BrowserTurnReason.GAVE_UP, 0);
        }
        if (passing || cleanupPending) {
            waiting.add(key);
            since.putIfAbsent(key, now);
            return BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, waiting.size());
        }
        if (holder == null && reserved.isEmpty() && full()) {
            waiting.add(key);
            since.putIfAbsent(key, now);
            return BrowserTurnAnswer.refused(BrowserTurnReason.FULL, new ArrayList<>(waiting).indexOf(key));
        }
        boolean resumed = false;
        String waited = null;
        if (holder == null && !reserved.isEmpty()) {
            String owner = reserved.firstEntry().getKey();
            boolean sameTurn = !parking.contains(owner) && !parking.contains(key) && conversationId != null
                && conversationId.equals(conversations.get(owner));
            if (reserved.get(owner) == BrowserSeatCause.PENDING && !key.equals(owner) && !sameTurn) {
                waiting.add(key);
                since.putIfAbsent(key, now);
                return held(owner);
            }
            resumed = true;
            waited = sameTurn ? owner : null;
            reserved.remove(owner);
            reserved.remove(key);
            reservedSince.remove(owner);
            waiting.remove(key);
        }
        if (holder == null) {
            grant(new BrowserTurnHolder(key, now));
            holder.inherited = resumed;
            if (waited != null) {
                giveBackLater(waited);
            }
        }
        if (holder.key.equals(key)) {
            holder.seat = false;
            Instant from = since.remove(key);
            if (from != null) {
                holder.waitedSince = from;
            }
            // 앞 카드의 붙잡은 때가 남으면, 오래 이어 간 뒤 새로 물었을 때 곧바로 30분이 지난 것으로 센다
            reservedSince.remove(key);
            dropReturns(key::equals);
            return BrowserTurnAnswer.GRANTED;
        }
        if (holder.seat && conversationId != null && conversationId.equals(holder.conversationId) && !parking.contains(holder.key)
            && !parking.contains(key)) {
            reserved.remove(key);
            waiting.remove(key);
            since.remove(key);
            String owner = holder.key;
            grant(new BrowserTurnHolder(key, now));
            holder.inherited = true;
            dropReturns(key::equals);
            giveBackLater(owner);
            return BrowserTurnAnswer.GRANTED;
        }
        waiting.add(key);
        since.putIfAbsent(key, now);
        return BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, approvals.size() + new ArrayList<>(waiting).indexOf(key) + 1);
    }


    BrowserTurnAnswer countHeld(String key, BrowserTurnAnswer answer, Instant now, Duration limit) {
        if (answer.reason() != BrowserTurnReason.HELD) {
            heldSince.remove(key);
        } else if (!heldSince.computeIfAbsent(key, unused -> now).plus(limit).isAfter(now)) {
            giveUp(key, now);
            return BrowserTurnAnswer.refused(BrowserTurnReason.GAVE_UP, 0);
        }
        return answer;
    }


    String expiredSeat(Instant now, Duration limit, boolean unknown, boolean remoteOpen) {
        if (holder != null || passing || unknown || remoteOpen || reserved.isEmpty() || !seats.awaited(this)) {
            return null;
        }
        var seat = reserved.firstEntry();
        if (seat.getValue() == BrowserSeatCause.DISPLACED || resuming.containsKey(seat.getKey())) {
            return null;
        }
        Instant since = reservedSince.computeIfAbsent(seat.getKey(), unused -> now);
        if (lastHumanInput != null && lastHumanInput.isAfter(since)) {
            since = lastHumanInput;
        }
        return since.plus(limit).isAfter(now) ? null : seat.getKey();
    }


    /**
     * 그 열쇠가 붙잡힌 자리 때문에 기다리는가. 줄을 바꾸지 않고 읽기만 한다. {@link #whileHuman} 과 {@link #peek} 이 {@code HELD} 로 답하는 조건과 같다.
     *
     * @param human 사람 차지 동안인가
     */
    Optional<BrowserHeldBy> heldBy(String key, boolean human) {
        if (holds(key) || reserved.isEmpty() || reserved.containsKey(key) || gaveUp.contains(key)) {
            return Optional.empty();
        }
        String owner = reserved.firstEntry().getKey();
        if (human) {
            return handedSeat()
                ? Optional.of(new BrowserHeldBy(conversations.get(owner)))
                : Optional.empty();
        }
        Long conversation = conversations.get(key);
        boolean sameTurn = !parking.contains(owner) && !parking.contains(key) && conversation != null && conversation.equals(conversations.get(owner));
        return holder == null && reserved.get(owner) == BrowserSeatCause.PENDING && !sameTurn
            ? Optional.of(new BrowserHeldBy(conversations.get(owner)))
            : Optional.empty();
    }


    private BrowserTurnAnswer held(String owner) {
        return new BrowserTurnAnswer(false, 0, BrowserTurnReason.HELD, conversations.get(owner));
    }


    /**
     * 앞 열쇠의 자리를 새 열쇠가 물려받는다. 쥔 쪽, 기다리는 줄, 맡아 둔 자리를 본다. 앞 열쇠가 줄에 없으면 거짓이다. 두 열쇠가 같으면 앞 실행이 기다린 시간과 포기한
     * 기억을 지운다. 남기면 이어 가는 실행이 시작하자마자 오래 기다렸다고 포기한다.
     */
    boolean replace(String from, String to, Instant now) {
        if (from.equals(to)) {
            gaveUp.remove(to);
            since.remove(to);
            heldSince.remove(to);
            reservedSince.remove(to);
        }
        if (passing || !inLine(from)) {
            return false;
        }
        if (holds(from)) {
            waiting.remove(to);
            grant(new BrowserTurnHolder(to, now));
            holder.inherited = true;
        } else if (returnsTo(from)) {
            // 자리를 쓰는 답이 아직 끝나지 않았다. 끝나면 이 실행이 바로 쥔다
            returns.replaceAll((answer, back) -> back.key().equals(from) ? new SeatReturn(to, true) : back);
        } else if (waiting.contains(from) && !from.equals(to)) {
            List<String> order = new ArrayList<>(waiting);
            order.remove(to);
            order.set(order.indexOf(from), to);
            waiting.clear();
            waiting.addAll(order);
        } else if (reserved.containsKey(from)) {
            LinkedHashMap<String, BrowserSeatCause> order = new LinkedHashMap<>();
            reserved.forEach((key, reason) -> order.put(Objects.equals(key, from) ? to : key, reason));
            reserved.clear();
            reserved.putAll(order);
        }
        SeatReturn back = returns.remove(from);
        if (back != null) {
            returns.put(to, back);
        }
        parking.remove(from);
        blocked.remove(from);
        resuming.remove(from);
        if (received.remove(from)) {
            received.add(to);
        }
        if (from.equals(lastReceived)) {
            lastReceived = to;
        }
        Long conversation = conversations.remove(from);
        if (conversation != null) {
            conversations.putIfAbsent(to, conversation);
        }
        return true;
    }


    /** 그 열쇠를 기다리는 줄의 맨 앞(쥔 쪽 뒤)에 세운다. 이미 쥐었으면 그대로다. */
    void toFront(String key) {
        if (holds(key)) {
            return;
        }
        List<String> rest = new ArrayList<>(waiting);
        rest.remove(key);
        waiting.clear();
        waiting.add(key);
        waiting.addAll(rest);
    }


    /**
     * 그 대화로 청한 열쇠와 그 열쇠가 낸 승인 열쇠를 줄의 모든 칸에서 뺀다. 포기 목록에서도 뺀다. 쥔 쪽이나 맡아 둔 자리를 뺐으면 끝난 일의 창을 정리할 때까지 새
     * 차례를 주지 않도록 표시한다.
     *
     * @return 쥔 쪽이나 맡아 둔 자리를 뺐으면 참
     */
    boolean dropConversation(Long conversationId) {
        Set<String> keys = new HashSet<>();
        conversations.forEach((key, id) -> {
            if (conversationId.equals(id)) {
                keys.add(key);
            }
        });
        approvalOrigins.forEach((key, origin) -> {
            if (keys.contains(origin)) {
                keys.add(key);
            }
        });
        if (holder != null && conversationId.equals(holder.conversationId)) {
            keys.add(holder.key);
        }
        returns.keySet().removeAll(keys);
        returns.values().removeIf(back -> keys.contains(back.key()));
        boolean freed = false;
        if (holder != null && keys.contains(holder.key)) {
            holder = null;
            freed = true;
        }
        for (String key : keys) {
            freed |= reserved.remove(key) != null;
            waiting.remove(key);
            parking.remove(key);
            blocked.remove(key);
            approvals.remove(key);
            gaveUp.remove(key);
            heldSince.remove(key);
            touch(key);
            forget(key);
        }
        if (freed) {
            cleanupPending = true;
        }
        return freed;
    }


    /** 줄에서 빠진 열쇠의 기억을 지운다. */
    void forget(String key) {
        if (!inLine(key)) {
            heldSince.remove(key);
            reservedSince.remove(key);
            approvalOrigins.remove(key);
            conversations.remove(key);
            resuming.remove(key);
            since.remove(key);
            returns.remove(key);
            received.remove(key);
        }
    }


    enum BrowserSeatCause {
        /** 이 일이 띄운 카드로 사람이 쓴다 */
        HANDED(BrowserTurnReason.HANDED),
        /** 같은 대화의 앞 답이 띄운 카드로 사람이 쓴다 */
        EARLIER_CARD(BrowserTurnReason.EARLIER_CARD),
        /** 다른 일이 띄운 카드로 사람이 쓴다. 이 일은 기다렸다가 차례를 돌려받는다 */
        DISPLACED(BrowserTurnReason.HUMAN),
        /** 이 일이 띄운 확인을 기다린다 */
        PENDING(BrowserTurnReason.HELD);


        final BrowserTurnReason answer;


        BrowserSeatCause(BrowserTurnReason answer) {
            this.answer = answer;
        }
    }

    /**
     * 카드를 마친 일이 이어 가기를 기다리는 표시다.
     *
     * @param at 표시한 시각. {@code resume-hold} 가 지나면 푼다. 붙잡힌 일이 도는 동안은 줄을 다시 볼 때마다 지금으로 옮긴다
     * @param holds 이어 갈 실행을 보내며 붙잡은 표. 비어 있지 않다
     */
    record ResumeMark(Instant at, Set<BrowserTurnHold> holds) {

        /** 같은 대화의 답이 끝나기를 기다리는 표가 있는가. */
        boolean deferred() {
            return holds.stream().anyMatch(BrowserTurnHold::deferred);
        }


        /** 고른 표를 뺀 표시다. 남은 표가 없으면 {@code null} 이다. */
        ResumeMark without(Predicate<BrowserTurnHold> gone) {
            Set<BrowserTurnHold> rest = holds.stream().filter(gone.negate()).collect(Collectors.toUnmodifiableSet());
            return rest.isEmpty() ? null : new ResumeMark(at, rest);
        }
    }

    /**
     * 자리를 돌려받을 열쇠다.
     *
     * @param key 카드를 띄운 일이나 그 일을 이어 가는 실행
     * @param started 이어 가는 실행이 이미 생겼는가. 생겼으면 {@link #replace} 가 표를 지웠으므로 표 없이도 돌려받는다
     */
    private record SeatReturn(String key, boolean started) {
    }

    /** 이 줄에서 브라우저 차례를 쥔 쪽이다. */
    static final class BrowserTurnHolder {
        final String key;
        Instant grantedAt;
        /** 이 차례를 기다리기 시작한 시각이다. 기다리지 않고 받았으면 {@code null} 이다 */
        Instant waitedSince;
        /** 받은 뒤 브라우저 호출이 통과했다 */
        boolean used;
        boolean inherited;
        /** 받을 열쇠를 기다리는 맡아 둔 자리다. {@code resume-hold} 안에 받지 않으면 놓인다 */
        boolean seat;
        /** 맡아 둔 자리였을 때의 까닭이다 */
        BrowserSeatCause reason;
        /** 맡아 둔 자리를 받을 대화다 */
        Long conversationId;


        BrowserTurnHolder(String key, Instant grantedAt) {
            this.key = key;
            this.grantedAt = grantedAt;
        }


        static BrowserTurnHolder seat(String key, BrowserSeatCause reason, Long conversationId, Instant now) {
            BrowserTurnHolder holder = new BrowserTurnHolder(key, now);
            holder.seat = true;
            holder.inherited = true;
            holder.reason = reason;
            holder.conversationId = conversationId;
            return holder;
        }
    }
}
