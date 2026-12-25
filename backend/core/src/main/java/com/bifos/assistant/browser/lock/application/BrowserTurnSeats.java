package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.lock.application.BrowserTurnLine.BrowserSeatCause;
import com.bifos.assistant.browser.lock.application.dto.BrowserHeldBy;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 차례 줄의 맡아 둔 자리와 포기를 다룬다(docs/features/browser/browser-lock/design.md 의 「차례 줄의 바뀜」, 「기다림과 포기」). 줄은
 * {@link BrowserTurns} 가 갖고, 이 부품은 그 줄을 잠그고 손댄다. 잠금 순서는 사용자 잠금이 먼저이고 줄의 잠금은 그 안에서만 잡는다.
 */
@Component
@RequiredArgsConstructor
public class BrowserTurnSeats {

    private final BrowserTurns turns;


    /** 사람이 가져왔다. 쥔 쪽이 있으면 까닭 {@code TAKEN} 으로 맡아 둔 자리에 둔다. 가져오기를 커밋한 뒤 부른다. */
    public void takenOver(Long userId) {
        turns.change(userId, line -> {
            line.reserveHolder(BrowserSeatCause.TAKEN);
            return null;
        });
    }


    /**
     * 그 대화의 일이 차례를 쥐었을 때만 사람 차지를 적고({@code humanHold}) 그 일을 까닭 {@code TAKEN} 으로 맡아 둔 자리에 둔다. 확인, 사람 차지, 옮기기를 줄의 잠금
     * 하나 안에서 해, 그사이 그 일이 끝나 다른 대화의 일이 차례를 받지 못한다. 사람 차지가 거절되면 줄을 바꾸지 않고 거절을 그대로 올린다. 받을 열쇠를 기다리는 맡아 둔
     * 자리는 쥔 일로 보지 않는다. {@link BrowserHandovers#takeOverWork} 가 사용자 잠금 안에서 부른다.
     *
     * @return 가져왔으면 참. 그 대화의 일이 쥐지 않았으면 사람 차지를 적지 않고 거짓
     */
    public boolean takenOverIn(Long userId, Long conversationId, Runnable humanHold) {
        // 줄의 잠금 안에서 하고 차례를 새로 주지 않는다. 사람 차지를 적는 일이 같은 스레드에서 줄의 잠금을 다시 잡아도 된다
        return turns.read(userId, false, line -> {
            if (line.holder == null || line.holder.seat || !conversationId.equals(line.conversations.get(line.holder.key))) {
                return false;
            }
            humanHold.run();
            line.reserveHolder(BrowserSeatCause.TAKEN);
            return true;
        });
    }


    /**
     * 돌려주기가 시작됐다. 맡아 둔 자리를 모두 "돌려주는 중" 으로 표시한다. 사용자 잠금 안에서 사람 차지를 비우기 전에 부른다.
     *
     * @return 표시한 열쇠. 이어 가지 않은 열쇠는 돌려주기 처리가 끝난 뒤 {@link BrowserTurns#holdForHandOver} 로 표시를 푼다
     */
    public Set<String> givingBack(Long userId) {
        return turns.change(userId, line -> {
            Instant now = turns.now();
            line.reserved.keySet().forEach(key -> line.resuming.put(key, now));
            return Set.copyOf(line.reserved.keySet());
        });
    }


    /**
     * 돌려주기가 그 일의 카드를 닫아 이어 간다. 그 열쇠를 "돌려주는 중" 으로 표시하고, 줄에 없으면(서버가 다시 떴다) 맡아 둔 자리를 다시 만든다(설계의 「돌려주기와
     * 이어 가기」 3번).
     */
    public void resuming(Long userId, String key, Long conversationId) {
        turns.change(userId, line -> {
            if (line.passing) {
                return null;
            }
            line.touch(key);
            line.remember(key, conversationId);
            if (!line.inLine(key)) {
                line.reserved.put(key, BrowserSeatCause.HANDED);
            }
            line.resuming.put(key, turns.now());
            return null;
        });
    }


    /**
     * 돌려주기가 그 일의 카드를 닫았지만 이어 가는 글을 넣지 못했다. "돌려주는 중" 표시를 풀고, 이미 받을 열쇠를 기다리며 쥔 자리면 맡아 둔 자리로 되돌려 다음
     * {@link BrowserTurns#refresh} 가 그 일의 상태로 정하게 한다. 되돌리지 않으면 올 답이 없는 자리를 {@code resume-hold} 동안 쥔다.
     */
    public void notResumed(Long userId, String key) {
        // 차례를 새로 주지 않고 되돌리기만 한다. 여기서 주면 되돌린 자리가 곧바로 다시 쥔 쪽이 된다
        turns.read(userId, null, line -> {
            line.resuming.remove(key);
            if (line.holds(key) && line.holder.seat) {
                line.reserveHolder(line.holder.reason);
            }
            return null;
        });
    }


    /** 그 열쇠가 승인 카드를 띄워 브라우저를 넘겼다. 쥔 쪽이면 놓고 다음에 차례를 준다(스펙 DECISION22). */
    public void release(Long userId, String key) {
        turns.change(userId, line -> {
            if (line.holds(key)) {
                line.reserveHolder(BrowserSeatCause.PENDING);
                line.reservedSince.putIfAbsent(key, turns.now());
            }
            return null;
        });
    }


    /** 일회성 조회를 마치고 차례를 맡겨 두지 않고 놓는다. 쓴 화면은 먼저 정리한 뒤 다음 차례를 준다. */
    public void releaseLookup(Long userId, String key) {
        boolean cleanup = turns.change(userId, line -> {
            boolean used = line.holds(key) && line.holder.used;
            if (line.holds(key)) {
                line.holder = null;
            }
            line.reserved.remove(key);
            line.reservedSince.remove(key);
            line.resuming.remove(key);
            line.waiting.remove(key);
            line.parking.remove(key);
            line.blocked.remove(key);
            line.approvals.remove(key);
            line.gaveUp.remove(key);
            line.touch(key);
            line.forget(key);
            if (used) {
                line.cleanupPending = true;
            }
            return used;
        });
        if (cleanup) {
            turns.refresh(userId);
        }
    }


    /**
     * 그 열쇠를 막은 붙잡힌 자리다. 다른 일이 승인이나 질문, 넘기기 카드의 확인을 기다리며 화면을 붙잡았을 때만 있다. 줄을 바꾸지 않으므로 카드 응답을
     * 만들 때 읽는다(browser-single-screen 설계 「붙잡힌 동안의 기다림」 의 링크).
     */
    public Optional<BrowserHeldBy> heldBy(Long userId, String key) {
        boolean human = turns.humanNow(userId);
        return turns.read(userId, Optional.empty(), line -> line.heldBy(key, human));
    }


    /**
     * 그 대화의 일을 줄에서 모두 뺀다. 평가 문항을 비울 때만 부른다. 문항이 남긴 확인 대기 자리가 다음 문항의 브라우저를 붙잡지 않게 한다
     * (docs/features/admin/agent-quality/design.md 의 「비우기」). 쥔 쪽이나 맡아 둔 자리를 뺐으면 바로 줄을 다시 봐, 끝난 일의 창을 정리한 뒤 다음 일에
     * 차례를 준다.
     */
    public void dropConversation(Long userId, Long conversationId) {
        if (conversationId == null || !turns.read(userId, false, line -> true)) {
            return;
        }
        if (turns.change(userId, line -> line.dropConversation(conversationId))) {
            turns.refresh(userId);
        }
    }


    /** 너무 오래 기다려 포기한 열쇠인가. */
    public boolean gaveUp(Long userId, String key) {
        return turns.read(userId, false, line -> line.gaveUp.contains(key));
    }


    /** 그 열쇠가 처음 기다리기 시작한 시각이다. 기다리지 않으면 비어 있다. */
    public Optional<Instant> waitingSince(Long userId, String key) {
        return turns.read(userId, Optional.empty(), line -> Optional.ofNullable(line.since.get(key)));
    }


    /** 너무 오래 기다린 열쇠를 줄에서 빼고 포기한 것으로 적는다. 그 일의 뒤 청하기는 {@code GAVE_UP} 이다(스펙 REQ10, DECISION13). */
    public void giveUp(Long userId, String key) {
        turns.change(userId, line -> {
            line.giveUp(key);
            return null;
        });
    }
}
