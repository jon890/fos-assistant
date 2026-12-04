package com.bifos.assistant.chat.delivery.application;

import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.delivery.infra.ResultDeliveryRepository;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 결과 전달 묶음을 읽는 자리다. 쓰기는 {@link ResultDeliveryRecorder} 가 갖는다.
 *
 * <p>주인 확인은 부르는 쪽이 마친 대화 번호로 부른다.
 */
@Service
@RequiredArgsConstructor
public class ResultDeliveryReads {

    private final ResultDeliveryRepository deliveries;


    /**
     * 그 대화의 일 번호마다 그 일의 결과 답 묶음이다. 한 일에 묶음이 여럿이면 가장 늦게 만든 것이다. 카드가 결과 답의 상태와 다시 전달에 쓴다.
     */
    @Transactional(readOnly = true)
    public Map<Long, ResultDelivery> byWork(Long conversationId) {
        Map<Long, ResultDelivery> byWork = new HashMap<>();
        deliveries.findByConversationIdAndWorkIdIsNotNullOrderByIdAsc(conversationId)
            .forEach(delivery -> byWork.put(delivery.workId(), delivery));
        return byWork;
    }
}
