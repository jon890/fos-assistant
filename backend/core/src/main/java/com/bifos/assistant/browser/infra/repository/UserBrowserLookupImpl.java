package com.bifos.assistant.browser.infra.repository;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserSeatMap;
import com.bifos.assistant.browser.domain.UserBrowser;
import jakarta.persistence.EntityManager;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 차례 줄이 답한 자리로 브라우저를 찾는다. {@code work_key} 로 찾지 않는다. 같은 대화의 새 답이 앞 답의 자리를 이어 쓰면 열쇠 칸 하나로는 앞 답의 카드가 자기 브라우저를
 * 잃는다.
 */
@RequiredArgsConstructor
public class UserBrowserLookupImpl implements UserBrowserLookup {

    private final EntityManager entityManager;
    /** 차례 줄이 이 저장소를 쓰므로 늦게 받는다. */
    private final ObjectProvider<BrowserSeatMap> seats;


    @Override
    public Optional<UserBrowser> find(BrowserKey browserKey) {
        return seats.getObject().assignedSeat(browserKey).flatMap(this::findSeat);
    }


    private Optional<UserBrowser> findSeat(BrowserSeat seat) {
        return entityManager.createQuery("select b from UserBrowser b where b.userId = :userId and b.seatNo = :seatNo", UserBrowser.class)
            .setParameter("userId", seat.userId())
            .setParameter("seatNo", seat.no())
            // 트랜잭션 밖에서도 부르므로 스트림으로 받지 않는다. 읽기 전에 연결이 닫힌다
            .getResultList()
            .stream()
            .findFirst();
    }
}
