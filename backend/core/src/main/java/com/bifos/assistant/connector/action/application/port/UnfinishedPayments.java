package com.bifos.assistant.connector.action.application.port;

import java.time.Instant;

/** 끝을 확인하지 못한 결제가 있는지 묻는 포트다. 브라우저 자동 중지가 쓴다. 구현은 {@code connector.payment} 가 갖는다. */
public interface UnfinishedPayments {

    /**
     * 그 사용자가 {@code since} 뒤에 화면을 넘겨받았거나 제출했고, 아직 끝나지 않았거나 결과를 모르는 결제가 있는가. 사용자가 휴대폰 앱에서만 승인하면 넘기기 카드가 없거나
     * 닫힌 뒤에도 결제 창은 브라우저에 남아 있다.
     */
    boolean unfinishedSince(long userId, Instant since);
}
