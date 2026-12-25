package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;

/**
 * {@link BrowserTurns} 가 일마다 두는 브라우저 줄이다. 자리를 받았는지와, 그 브라우저를 지금 누가 조작하는지를 갖는다. 모든 칸은 배정 잠금 안에서만 쓴다.
 *
 * <p>한 브라우저는 비서 일과 그 일이 낸 승인한 실행 가운데 하나만 조작한다. 사람 차지는 카드가 갖고, 여기에는 마지막으로 읽은 값만 둔다.
 */
@RequiredArgsConstructor
final class BrowserWorkLine {

    final BrowserKey browserKey;
    /** 자리를 받았는가. */
    boolean assigned;
    /** 자리를 비우는 중인가. 비우는 동안에는 새 조작을 받지 않는다. 비우지 못했으면 다음 훑기가 다시 비운다. */
    boolean closing;
    /** 자리를 받은 때다. */
    Instant grantedAt;
    /** 자리를 받은 뒤 조작한 적이 있는가. */
    boolean used;
    /** 자리나 조작 차례를 처음 청한 때다. 기다리지 않으면 없다. 다시 청해도 늘리지 않는다. */
    Instant waitingSince;
    /** 자리나 조작 차례가 왔다고 이미 알렸는가. */
    boolean offered;
    /** 받은 자리를 쓰지 못해 다음 일에 넘긴 때다. 그 뒤에 온 일로 보고 차례를 고른다. */
    Instant passedAt;
    /** 지금 조작하는 쪽의 키다. 비서 일이면 일의 키, 승인한 실행이면 그 승인의 키다. */
    String actor;
    /** 마지막으로 읽었을 때 사람이 카드로 넘겨받았는가. 그동안 기다리는 승인과 비서 일에 조작 차례를 주지 않는다. */
    boolean human;
    /** 조작 차례를 기다리는 승인한 실행이다. 먼저 청한 순서다. */
    final Set<String> approvals = new LinkedHashSet<>();
    /** 자리가 없으면 멈췄다가 받으면 다시 실행하는 일(하위 작업)인가. */
    boolean parks;
    /** 그 일이 막힌 뒤 브라우저 호출이 통과한 적이 없는가. */
    boolean blocked;
    /** 너무 오래 기다려 포기했는가. */
    boolean gaveUp;
    /** 카드를 닫고 이어 갈 실행을 만드는 중이라 자리를 지키기 시작한 때다. */
    Instant resumingAt;
    /** 마지막으로 손댄 차례 번호다. 상태를 묻는 동안 손댄 줄의 답을 버린다. */
    long touched;


    boolean works() {
        return browserKey.work().equals(actor);
    }


    /** 자리를 고를 때 보는 순서다. */
    Instant order() {
        return passedAt != null && passedAt.isAfter(waitingSince) ? passedAt : waitingSince;
    }


    boolean waitsForSeat() {
        return !assigned && waitingSince != null && !gaveUp;
    }


    /** 비서 일이 조작할 수 있는가. */
    boolean freeForWork() {
        return assigned && !closing && (actor == null || works());
    }


    void waitFrom(Instant now) {
        if (waitingSince == null) {
            waitingSince = now;
        }
    }


    void seated(Instant now) {
        assigned = true;
        closing = false;
        used = false;
        actor = null;
        grantedAt = now;
    }


    /** 조작하던 쪽이 놓았다. 기다리던 승인이 있으면 그 승인이 받는다. */
    Optional<String> nextApproval() {
        if (!assigned || closing || human || actor != null || approvals.isEmpty()) {
            return Optional.empty();
        }
        actor = approvals.iterator().next();
        approvals.remove(actor);
        used = true;
        return Optional.of(actor);
    }


    /** 끝난 일이다. 기다린 기억을 지워 자리를 다시 받지 않게 한다. */
    void stopWaiting() {
        waitingSince = null;
        blocked = false;
        gaveUp = false;
    }


    /** 자리를 돌려줬다. 그사이 다시 청했으면 기다리는 줄로 남는다. */
    void unseated() {
        assigned = false;
        closing = false;
        used = false;
        offered = false;
        human = false;
        actor = null;
        grantedAt = null;
    }


    /** 지울 수 있는 줄인가. 자리도, 기다림도, 답할 기억도 없다. */
    boolean empty() {
        return !assigned && waitingSince == null && approvals.isEmpty() && !blocked && !gaveUp;
    }
}
