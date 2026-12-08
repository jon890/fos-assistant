package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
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

/**
 * {@link BrowserTurns} 가 사용자마다 두는 브라우저 차례 줄이다. 모든 칸과 메서드는 이 객체를 잠그고 쓴다. 차례를 주는 순서는 맡아 둔 자리, 기다리는 비서
 * 일이다(docs/features/browser/browser-lock/design.md 의 「차례 줄의 바뀜」).
 */
final class BrowserTurnLine {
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
    final LinkedHashMap<String, BrowserTurnReason> reserved = new LinkedHashMap<>();
    /** 이어 가는 길로 카드를 닫는 중이라 표시한 열쇠와 그 시각이다. 표시한 자리는 카드 상태와 상관없이 지킨다 */
    final Map<String, Instant> resuming = new HashMap<>();
    /** 열쇠마다 청할 때 받은 대화 번호다. 맡아 둔 자리를 같은 대화의 새 turn 이 받는다 */
    final Map<String, Long> conversations = new HashMap<>();
    /** 끝난 열쇠다. 줄을 놓은 뒤 비서 일의 탭을 닫으라는 사건으로 낸다 */
    final List<String> ended = new ArrayList<>();
    /** 맡아 둔 자리를 받은 열쇠다. 앞 열쇠의 탭을 함께 넘기라는 사건으로 낸다 */
    final List<Map.Entry<String, String>> handed = new ArrayList<>();
    /** 열쇠마다 마지막으로 청하거나 손댄 차례 번호다 */
    final Map<String, Long> touched = new HashMap<>();
    long changes;


    /** 그 열쇠에 손댄 차례 번호를 적는다. 훑기가 묻는 동안 손댄 열쇠의 답을 버리는 데 쓴다. */
    void touch(String key) {
        touched.put(key, ++changes);
    }


    /** 청할 때 받은 대화 번호를 적는다. */
    void remember(String key, Long conversationId) {
        if (conversationId != null) {
            conversations.put(key, conversationId);
        }
    }


    /** 기다리는 줄에서 빠질 상태인가. 끝났거나, 사람의 다른 손을 기다리며 멈췄다. */
    static boolean leaves(HolderState state) {
        return state == HolderState.GONE || state == HolderState.PARKED || state == HolderState.IDLE;
    }


    boolean holds(String key) {
        return holder != null && holder.key.equals(key);
    }


    /** 그 열쇠가 줄의 어느 칸에든 남았는가. */
    boolean inLine(String key) {
        return holds(key) || waiting.contains(key) || parking.contains(key) || blocked.contains(key) || reserved.containsKey(key)
            || approvals.contains(key);
    }


    /** 사람 차지 동안 쥔 쪽을 맡아 둔 자리로 옮긴다. 받을 열쇠를 기다리던 자리면 맨 앞으로 되돌린다. */
    void reserveHolder(BrowserTurnReason reason) {
        if (holder == null) {
            return;
        }
        String key = holder.key;
        BrowserTurnReason kept = holder.seat ? holder.reason : reason;
        holder = null;
        if (reserved.containsKey(key)) {
            return;
        }
        LinkedHashMap<String, BrowserTurnReason> rest = new LinkedHashMap<>(reserved);
        reserved.clear();
        reserved.put(key, kept);
        reserved.putAll(rest);
    }


    /** 사람 차지 동안의 답이다. 맡아 둔 열쇠면 그 까닭이고, 아니면 기다리는 줄에 선다. 앞에 선 수는 세지 않는다. */
    BrowserTurnAnswer whileHuman(String key, Instant now) {
        if (gaveUp.contains(key)) {
            return BrowserTurnAnswer.refused(BrowserTurnReason.GAVE_UP, 0);
        }
        BrowserTurnReason reason = reserved.get(key);
        if (reason != null) {
            return BrowserTurnAnswer.refused(reason, 0);
        }
        waiting.add(key);
        since.putIfAbsent(key, now);
        return BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0);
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
        if (!human && holder == null && reserved.isEmpty() && first) {
            approvals.remove(key);
            holder = new BrowserTurnHolder(key, now);
        }
        if (holds(key)) {
            holder.seat = false;
            since.remove(key);
            return BrowserTurnAnswer.GRANTED;
        }
        approvals.add(key);
        since.putIfAbsent(key, now);
        if (human) {
            return BrowserTurnAnswer.refused(BrowserTurnReason.HUMAN, 0);
        }
        return BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, new ArrayList<>(approvals).indexOf(key) + 1);
    }


    /** 너무 오래 기다린 열쇠를 줄에서 빼고 포기한 것으로 적는다. 쥔 쪽이면 놓는다. */
    void giveUp(String key) {
        if (holds(key)) {
            holder = null;
        }
        waiting.remove(key);
        approvals.remove(key);
        parking.remove(key);
        blocked.remove(key);
        since.remove(key);
        gaveUp.add(key);
    }


    /**
     * 쥔 쪽이 비었으면 다음에 차례를 준다. 맡아 둔 자리가 먼저이고 그다음 기다리는 줄이다. 맡아 둔 자리는 받을 열쇠가 올 때까지 그 자리 자체가 쥔 쪽이다.
     *
     * @return 차례를 받은 열쇠. 사건은 잠금 밖에서 낸다
     */
    Optional<String> promote(Instant now) {
        if (holder != null) {
            return Optional.empty();
        }
        if (!reserved.isEmpty()) {
            Map.Entry<String, BrowserTurnReason> first = reserved.entrySet().iterator().next();
            reserved.remove(first.getKey());
            holder = BrowserTurnHolder.seat(first.getKey(), first.getValue(), conversations.get(first.getKey()), now);
            return Optional.of(first.getKey());
        }
        LinkedHashSet<String> next = approvals.isEmpty() ? waiting : approvals;
        if (next.isEmpty()) {
            return Optional.empty();
        }
        String key = next.removeFirst();
        since.remove(key);
        holder = new BrowserTurnHolder(key, now);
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
        if (holder == null) {
            holder = new BrowserTurnHolder(key, now);
        }
        if (holder.key.equals(key)) {
            holder.seat = false;
            since.remove(key);
            return BrowserTurnAnswer.GRANTED;
        }
        if (holder.seat && conversationId != null && conversationId.equals(holder.conversationId) && !parking.contains(holder.key)
            && !parking.contains(key)) {
            handed.add(Map.entry(holder.key, key));
            waiting.remove(key);
            since.remove(key);
            holder = new BrowserTurnHolder(key, now);
            return BrowserTurnAnswer.GRANTED;
        }
        waiting.add(key);
        since.putIfAbsent(key, now);
        return BrowserTurnAnswer.refused(BrowserTurnReason.OTHER, approvals.size() + new ArrayList<>(waiting).indexOf(key) + 1);
    }


    /** 앞 열쇠의 자리를 새 열쇠가 물려받는다. 쥔 쪽, 기다리는 줄, 맡아 둔 자리를 본다. 앞 열쇠가 줄에 없으면 거짓이다. */
    boolean replace(String from, String to, Instant now) {
        if (!inLine(from)) {
            return false;
        }
        handed.add(Map.entry(from, to));
        if (holds(from)) {
            waiting.remove(to);
            holder = new BrowserTurnHolder(to, now);
        } else if (waiting.contains(from)) {
            List<String> order = new ArrayList<>(waiting);
            order.remove(to);
            order.set(order.indexOf(from), to);
            waiting.clear();
            waiting.addAll(order);
        } else if (reserved.containsKey(from)) {
            LinkedHashMap<String, BrowserTurnReason> order = new LinkedHashMap<>();
            reserved.forEach((key, reason) -> order.put(Objects.equals(key, from) ? to : key, reason));
            reserved.clear();
            reserved.putAll(order);
        }
        parking.remove(from);
        blocked.remove(from);
        resuming.remove(from);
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


    /** 줄에서 빠진 열쇠의 기억을 지운다. */
    void forget(String key) {
        if (!inLine(key)) {
            conversations.remove(key);
            resuming.remove(key);
            since.remove(key);
        }
    }


    /** 이 줄에서 브라우저 차례를 쥔 쪽이다. */
    static final class BrowserTurnHolder {
        final String key;
        Instant grantedAt;
        /** 받은 뒤 브라우저 호출이 통과했다 */
        boolean used;
        /** 받을 열쇠를 기다리는 맡아 둔 자리다. {@code resume-hold} 안에 받지 않으면 놓인다 */
        boolean seat;
        /** 맡아 둔 자리였을 때의 까닭이다 */
        BrowserTurnReason reason;
        /** 맡아 둔 자리를 받을 대화다 */
        Long conversationId;


        BrowserTurnHolder(String key, Instant grantedAt) {
            this.key = key;
            this.grantedAt = grantedAt;
        }


        static BrowserTurnHolder seat(String key, BrowserTurnReason reason, Long conversationId, Instant now) {
            BrowserTurnHolder holder = new BrowserTurnHolder(key, now);
            holder.seat = true;
            holder.reason = reason;
            holder.conversationId = conversationId;
            return holder;
        }
    }
}
