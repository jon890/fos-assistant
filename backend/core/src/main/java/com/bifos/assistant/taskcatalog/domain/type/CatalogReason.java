package com.bifos.assistant.taskcatalog.domain.type;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/** 할 일 화면이 남긴 사건의 까닭이다. 코드가 {@code decision_feedback_event.reason_code} 에 저장된다. */
@Getter
@RequiredArgsConstructor
@Accessors(fluent = true)
public enum CatalogReason {
    /** 제안을 숨겼다. */
    HIDE("TASK_CATALOG_HIDE"),
    /** 제안을 시작했다. */
    START("TASK_CATALOG_START"),
    /** 「이런 건 빼 줘」 로 뺐다. */
    EXCLUDE("TASK_CATALOG_EXCLUDE"),
    /** 멈춘 일을 다시 시켰다. */
    RESUME("TASK_CATALOG_RESUME"),
    /** 다시 시키려고 멈춤을 놓았다. */
    RELEASE("TASK_CATALOG_RELEASE"),
    /** 숨기거나 다시 시킨 것을 되돌렸다. */
    RESTORE("TASK_CATALOG_RESTORE");


    private final String code;


    /** 저장된 까닭이 이것인가. 모르는 코드와 null 은 어느 까닭도 아니다. */
    public boolean matches(String stored) {
        return code.equals(stored);
    }
}
