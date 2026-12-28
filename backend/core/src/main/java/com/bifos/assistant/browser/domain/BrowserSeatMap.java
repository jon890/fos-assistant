package com.bifos.assistant.browser.domain;

import java.util.Optional;

/** 어느 일이 어느 자리를 쓰는지 답한다. 답은 메모리의 차례 줄이 갖는다. */
public interface BrowserSeatMap {

    /** 그 일이 쓰는 자리다. 자리를 받지 않은 일이면 첫 자리다. */
    BrowserSeat seat(BrowserKey browserKey);


    /** 새 작업이 첫 켜기를 요청할 때 쓸 자리다. 다른 접근은 이미 배정된 자리를 쓴다. */
    default BrowserSeat seatForStart(BrowserKey browserKey) {
        return seat(browserKey);
    }


    /** 이미 정해진 자리다. 여러 자리를 쓸 수 있고 어느 자리인지 모르면 비어 있다. */
    default Optional<BrowserSeat> assignedSeat(BrowserKey browserKey) {
        return Optional.of(seat(browserKey));
    }
}
