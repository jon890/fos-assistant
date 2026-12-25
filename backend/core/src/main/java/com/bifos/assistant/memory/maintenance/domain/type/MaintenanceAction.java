package com.bifos.assistant.memory.maintenance.domain.type;

import java.util.Locale;

/** 바로 보관하는 규칙의 종류다. 보관 사건의 {@code reason_code} 에 이름 그대로 저장되므로 값을 바꾸면 마이그레이션이 필요하다. */
public enum MaintenanceAction {
    /** 오래 실리지 않고 부정 신호가 쌓인 항목의 보관이다. */
    ARCHIVE,
    /** 같은 글(지문 일치)의 정리다. */
    DEDUP;


    /** 보관한 버전에 남는 까닭의 끝 글이다. */
    public String reason() {
        return name().toLowerCase(Locale.ROOT);
    }
}
