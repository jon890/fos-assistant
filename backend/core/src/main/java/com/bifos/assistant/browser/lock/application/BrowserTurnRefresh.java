package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.lock.application.BrowserTurnLine.BrowserSeatCause;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders.HolderState;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.BrowserTurnLine.BrowserTurnHolder;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 브라우저와 카드에서 읽은 상태를 한 사람의 잠금 안에서 반영한다. 그 잠금 안에는 자리마다 차례 줄이 있다. */
@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BrowserTurnRefresh {

    record Result(Optional<String> granted, boolean cleanup, String expired) {
    }


    static Result apply(BrowserTurnLine line, Map<String, HolderState> states, long since, Instant now,
        BrowserTurnProperties properties, Optional<HumanCharge> human, Optional<BrowserTurnHolders.HandoffSeat> handoff,
        boolean remoteOpen, Set<String> keys) {
        // 묻는 동안 다시 청하거나 손댄 열쇠의 답은 그 전 상태라 버린다. 이어 가 브라우저를 쓰는 열쇠를 옛 상태로 놓지 않는다
        states.keySet().removeIf(key -> line.touched.getOrDefault(key, 0L) > since);
        Duration resumeHold = properties.resumeHold();
        if (!line.reserved.isEmpty()) {
            List.copyOf(line.heldSince.keySet()).stream()
                .filter(key -> !line.heldSince.get(key).plus(properties.heldGiveUpAfter()).isAfter(now))
                .forEach(key -> line.giveUp(key, now));
        } else {
            line.heldSince.clear();
        }
        line.keepHeldWhileActive(states, now);
        line.resuming.values().removeIf(mark -> !mark.at().plus(resumeHold).isAfter(now));
        states.keySet().removeIf(line.resuming::containsKey);
        if (line.holder != null) {
            states.remove(line.approvalOrigins.get(line.holder.key));
        }
        // 카드나 질문을 남기고 끝난 답도 더는 돌지 않는다. 남긴 것의 종류로 나누지 않는다
        line.dropReturns(key -> states.containsKey(key) && states.get(key) != HolderState.ACTIVE);
        line.waiting.removeIf(key -> BrowserTurnLine.leaves(states.get(key)));
        line.parking.removeIf(key -> states.get(key) == HolderState.GONE);
        line.approvals.removeIf(key -> states.get(key) == HolderState.GONE);
        line.gaveUp.removeIf(key -> states.get(key) == HolderState.GONE);
        line.blocked.removeIf(key -> states.get(key) == HolderState.GONE);
        boolean finishedSeat = line.reserved.keySet().stream().anyMatch(key -> states.get(key) == HolderState.GONE);
        line.dropReserved(key -> states.containsKey(key) && states.get(key) != HolderState.HANDED
            && states.get(key) != HolderState.ACTIVE && states.get(key) != HolderState.HOLDING);
        boolean finished = line.holder != null && (line.holder.used || line.holder.seat) && states.get(line.holder.key) == HolderState.GONE;
        if (line.holder != null) {
            settleHolder(line, states.get(line.holder.key), now, properties);
        }
        if (humanHolds(human)) {
            holdForHuman(line, human);
        }
        // 카드를 띄운 일의 자리만 맡는다. 다른 줄에도 맡으면 한 일이 두 자리를 받는다
        handoff.filter(card -> line.seats.of(card.key()) == line).ifPresent(card -> {
            line.reserveCard(card.key(), card.conversationId());
            if (!line.reserved.isEmpty()) {
                line.reservedSince.put(line.reserved.firstEntry().getKey(), card.at());
            }
        });
        line.reserved.keySet().forEach(key -> line.reservedSince.putIfAbsent(key, now));
        String expired = line.expiredSeat(now, properties.cardHold(), human.isEmpty(), remoteOpen);
        if (!line.reserved.isEmpty() || humanHolds(human)) {
            line.cleanupPending = false;
        } else if ((finished || finishedSeat) && line.holder == null) {
            line.cleanupPending = true;
        }
        boolean cleanup = expired != null || (line.cleanupPending && line.holder == null && line.reserved.isEmpty() && !humanHolds(human) && !line.passing);
        if (cleanup) {
            line.passing = true;
            line.cleanupPending = false;
        }
        Optional<String> granted = Optional.empty();
        if (!humanHolds(human)) {
            granted = line.promote(now);
        }
        line.wake();
        line.touched.keySet().removeIf(key -> line.touched.get(key) <= since && !line.inLine(key));
        keys.forEach(line::forget);
        return new Result(granted, cleanup, expired);
    }


    /**
     * 사람 차지 동안 쥔 쪽을 맡아 둔 자리로 옮기고, 자리마다 자기 카드(같은 대화의 앞 답이 띄운 카드도 든다)인지 남의 카드인지 적는다. 사람 차지를 읽지 못했으면 어느 일의 카드인지 모르므로 남의 카드로
     * 보고 기다리게 한다. 읽게 되면 바로잡는다.
     */
    static void holdForHuman(BrowserTurnLine line, Optional<HumanCharge> human) {
        line.reserveHolder(BrowserSeatCause.DISPLACED);
        human.ifPresent(charge -> line.settleCauses(charge.cards()));
    }


    private static void settleHolder(BrowserTurnLine line, HolderState state, Instant now, BrowserTurnProperties current) {
        BrowserTurnHolder holder = line.holder;
        if (holder.seat) {
            if (line.resuming.containsKey(holder.key)) {
                // 이어 갈 실행을 기다리는 표시가 있으면 그 표시의 시간으로 센다. 앞 답이 3분 넘게 돌아도 끝난 뒤부터 센다
                return;
            }
            if (state == HolderState.HOLDING) {
                // 카드의 사람 차지는 끝났어도 함께 띄운 질문이 열려 있다. 이어 갈 실행을 잠깐 기다리는 자리로 두면 답하기 전에 놓는다
                line.holdForAnswer(now);
            } else if (!holder.grantedAt.plus(current.resumeHold()).isAfter(now)) {
                log.info("browser turn resume seat lapsed");
                line.releaseHolder(now);
            } else if (state == HolderState.GONE || state == HolderState.PARKED || state == HolderState.IDLE) {
                // 표시가 없으면 카드가 어떤 까닭으로 닫혔든 받을 실행이 없다
                line.releaseHolder(now);
            }
            return;
        }
        if (state == null) {
            return;
        }
        switch (state) {
            case HOLDING -> line.holdForAnswer(now);
            case GONE, PARKED, IDLE -> line.releaseHolder(now);
            case HANDED -> line.reserveHolder(BrowserSeatCause.HANDED);
            case ACTIVE -> {
                if (holder.used) {
                    return;
                }
                boolean parks = line.parking.contains(holder.key);
                Duration hold = parks ? current.subtaskStartHold() : current.grantHold();
                if (holder.grantedAt.plus(hold).isAfter(now)) {
                    return;
                }
                if (parks) {
                    line.seats.bringOldest(line);
                }
                if (!parks) {
                    line.releaseHolder(now);
                } else if (!line.waiting.isEmpty()) {
                    // 받은 차례를 자리가 없어 쓰지 못한 하위 작업이다. 놓고 줄의 맨 앞 다음에 다시 선다
                    String key = holder.key;
                    line.holder = null;
                    String first = line.waiting.removeFirst();
                    line.toFront(key);
                    line.toFront(first);
                } else {
                    holder.grantedAt = now;
                }
            }
        }
    }


    /**
     * {@link BrowserHumanCharge#known} 으로 읽은 쪽이 줄의 잠금 안에서 쓸 사람 차지다. 그 값은 앞서 본 마지막 판정이므로, 잠금을 기다리는 사이 카드가 열렸든
     * 끝났든 지금 마지막 판정이 앞선다. 옛 사람 차지로 방금 받은 차례를 맡아 둔 자리로 옮기지 않게 한다. 마지막 판정이 없으면 읽은 값이다.
     */
    static Optional<HumanCharge> current(Optional<HumanCharge> read, Optional<HumanCharge> last) {
        return last.or(() -> read);
    }


    /**
     * DB 를 직접 읽은 훑기가 줄의 잠금 안에서 쓸 사람 차지다. 잠금 밖에서 읽은 뒤 잠금을 기다리는 사이 카드가 열려 사람 차지를 적었으면 그 마지막 판정이 앞선다.
     * 사람 차지로만 바꾸므로 차례를 더 주는 쪽으로는 바뀌지 않는다(docs/features/admin/eval-screen-actions/design.md 의 「동작하는 때와 기다림」).
     */
    static Optional<HumanCharge> latest(Optional<HumanCharge> read, Optional<HumanCharge> last) {
        return last.filter(HumanCharge::human).or(() -> read);
    }


    /**
     * 훑기가 사람 차지로 읽었지만 그 뒤에 시작한 읽기가 사람 없음을 마지막 판정으로 적었는가. 참이면 읽은 값과 그 값으로 물은 열쇠 상태가 모두 옛것이라 버린다.
     * 마지막 판정만 보고 차례를 주지 않고, 부르는 쪽이 DB 를 다시 읽는다.
     */
    static boolean outdated(Optional<HumanCharge> read, Optional<HumanCharge> last) {
        return read.filter(HumanCharge::human).isPresent() && last.filter(charge -> !charge.human()).isPresent();
    }


    /** 사람 차지인가. 읽지 못했으면 사람 차지로 보고 차례를 주지 않는다. */
    static boolean humanHolds(Optional<HumanCharge> human) {
        return human.map(HumanCharge::human).orElse(true);
    }
}
