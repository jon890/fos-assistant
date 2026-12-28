package com.bifos.assistant.chat.modelchoice.domain;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;

/** 공용 하루 한도를 다 써 시작하지 않았다. 판정할 때 본 한도가 다시 채워지는 때를 함께 들어, 뒤에서 알리는 자리가 그 한도의 날로 센다. */
public class SharedQuotaExhaustedException extends ApiException {

    private final transient Instant resetsAt;


    public SharedQuotaExhaustedException(Instant resetsAt) {
        super(ErrorCode.SHARED_QUOTA_EXHAUSTED, "the shared usage of today is used up");
        this.resetsAt = resetsAt;
    }


    /** 판정할 때 본 한도가 다시 채워지는 다음 0시다. */
    public Instant resetsAt() {
        return resetsAt;
    }
}
