package com.bifos.assistant.memory.taskknowledge.application.dto;

/**
 * 약관으로 AI 접속을 금지한 사이트의 안내다(docs/features/browser/login-keep/design.md 「약관 안내」).
 *
 * @param siteKey 공용 playbook 의 사이트 key
 * @param site 안내를 보인 기록({@code user_site_notice} 의 {@code TERMS})에 적는 등록 도메인. playbook 의 첫 도메인에서 낸다
 * @param notice 사용자에게 보일 안내 문장. {@code terms} 절 본문의 첫 줄이다
 */
public record SiteTerms(String siteKey, String site, String notice) {
}
