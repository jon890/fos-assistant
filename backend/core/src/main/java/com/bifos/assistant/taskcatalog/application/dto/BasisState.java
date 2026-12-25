package com.bifos.assistant.taskcatalog.application.dto;

/** 비서 제안의 근거에 지금 걸린 제어다. 저장하지 않고 사건에서 만든다. */
public enum BasisState {
    OPEN,
    HIDDEN,
    STARTED,
    /** 「이런 건 빼 줘」 로 뺐다. */
    EXCLUDED
}
