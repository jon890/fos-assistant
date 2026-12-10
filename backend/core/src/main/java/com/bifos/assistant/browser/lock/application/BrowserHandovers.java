package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.lock.application.dto.BrowserGivenBack;
import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 사람의 두 명시 동작인 「직접 할게요」 와 「돌려주기」 를 조율한다(docs/features/browser/browser-lock/design.md 의 「가져오기와 멈춤」, 「돌려주기와 이어
 * 가기」).
 *
 * <p>잠금 순서는 하나다. 사용자 잠금({@link BrowserLoginHold#exclusive})을 먼저 잡고 차례 줄의 잠금은 그 안에서만 잡는다. 돌려주기는 사람 차지를 비우기 전에
 * 맡아 둔 자리를 모두 "돌려주는 중" 으로 표시해, 이어 가기 처리 전에 훑기가 먼저 돌아도 그 자리를 빼지 않게 한다. 이어 갈 카드를 고르고 닫는 일은
 * {@link BrowserGivenBack} 을 듣는 {@code connector} 가 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserHandovers {

    private final BrowserHumanHold holds;
    private final BrowserLoginHold userLocks;
    private final BrowserTurnSeats seats;
    private final ApplicationEventPublisher events;


    /**
     * 사람이 브라우저를 가져온다. 쥔 비서 일은 맡아 둔 자리로 옮겨, 그 일의 다음 브라우저 호출이 {@code TAKEN} 으로 멈춘다.
     *
     * @param origin 대화 패널에서 가져왔으면 그 대화의 공개 번호
     */
    public void takeOver(Long userId, String origin) {
        userLocks.exclusive(userId, () -> {
            holds.takeOver(userId, origin);
            seats.takenOver(userId);
            return null;
        });
    }


    /**
     * 그 대화의 비서 일이 차례를 쥐었을 때만 사람이 브라우저를 가져온다. 같은 사용자의 다른 대화가 쥔 일은 멈추지 않는다. 평가 문항의 차례 도중 가져오기가 부른다
     * (docs/features/admin/eval-screen-actions/design.md 의 「동작하는 때와 기다림」). 쥔 일을 먼저 맡아 둔 자리로 옮기므로, 사람 차지를 적기 전에 그 일이 다시
     * 청해도 차례는 그 일에게만 돌아가고 다음 청하기가 {@code TAKEN} 으로 멈춘다.
     *
     * @return 가져왔으면 참. 그 대화의 일이 쥐지 않았으면 아무것도 바꾸지 않고 거짓
     */
    public boolean takeOverWork(Long userId, String origin, Long conversationId) {
        return userLocks.exclusive(userId, () -> {
            if (!seats.takenOverIn(userId, conversationId)) {
                return false;
            }
            holds.takeOver(userId, origin);
            return true;
        });
    }


    /**
     * 사람이 브라우저를 돌려준다. 가져오지 않았어도 열린 넘기기 카드의 일을 이어 가게 사건을 낸다.
     *
     * @param handoffId 멈춘 일의 카드에서 눌렀으면 그 넘기기 번호
     */
    public void giveBack(Long userId, UUID handoffId) {
        Set<String> marked = new HashSet<>();
        Optional<Instant> heldAt = userLocks.exclusive(userId, () -> {
            marked.addAll(seats.givingBack(userId));
            return holds.giveBack(userId);
        });
        try {
            events.publishEvent(new BrowserGivenBack(userId, heldAt.orElse(null), handoffId, Set.copyOf(marked)));
        } catch (RuntimeException ex) {
            // 이어 가기를 못 해도 사람 차지는 풀렸다. 멈춘 일의 카드 단추로 다시 할 수 있다
            log.warn("browser given back event failed userId={} kind={}", userId, ex.getClass().getSimpleName());
        }
    }
}
