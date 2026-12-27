package com.bifos.assistant.user.application;

import com.bifos.assistant.user.domain.entity.UserPurchaseReach;
import com.bifos.assistant.user.domain.type.PurchaseStage;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.infra.repository.PurchaseReachRepository;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 맡은 구매가 사이트마다 어디까지 갔는지 적는다(docs/features/connectors/purchase-site-reach/design.md 「저장」). 사이트는 등록 도메인이다. 상품, 금액, 주문
 * 번호는 받지 않는다.
 */
@Service
@RequiredArgsConstructor
public class PurchaseReach {

    private final PurchaseReachRepository reaches;
    private final AppUserRepository users;
    private final Clock clock;


    /** 그 사이트의 단계를 올린다. 지금보다 뒤 단계일 때만 단계와 시각을 함께 바꾼다. 없는 사용자는 적지 않는다. 부르는 쪽 트랜잭션 안에서 돈다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void reach(Long userId, String site, PurchaseStage stage) {
        if (!users.existsById(userId)) {
            return;
        }
        List<PurchaseStage> earlier = Arrays.stream(PurchaseStage.values()).filter(one -> one.compareTo(stage) < 0).toList();
        reaches.raise(userId, site, stage, clock.instant().truncatedTo(ChronoUnit.MICROS), earlier);
    }


    /** 그 사용자가 사이트마다 가장 멀리 간 단계다. 다른 사용자의 기록은 읽지 않는다. */
    @Transactional(readOnly = true)
    public Map<String, PurchaseStage> farthest(Long userId) {
        return reaches.findByIdUserId(userId).stream().collect(Collectors.toMap(row -> row.id().site(), UserPurchaseReach::stage));
    }
}
