package com.bifos.assistant.user.domain.type;

/** 사이트마다 한 번만 보이는 안내의 종류다(docs/features/browser/login-keep/design.md 「사이트마다 한 번의 기록」). 이름이 DB 에 남으므로 바꾸지 않는다. */
public enum SiteNoticeKind {
    /** 로그인 상태 유지를 켰다는 안내 */
    KEEP,
    /** 약관이 AI 접속을 금지한다는 안내 */
    TERMS
}
