package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.List;

/**
 * 로그인 카드가 그릴 상태다(docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」). 값과 화면 글은 없다. 문구는 웹이 단계와
 * {@code notice} 로 정한다(설계 DECISION19).
 *
 * @param site 로그인 화면의 등록 도메인. 판정하지 못했으면 빈 글
 * @param siteName 사이트를 부르는 이름
 * @param step 지금 단계
 * @param fields 카드에 보일 칸({@code username}, {@code password}, {@code code})
 * @param notice 직전 결과({@code wrong}, {@code saved}, {@code save_unavailable}, {@code save_skipped}). 없으면 null
 * @param tab 원격 화면으로 열 탭. 로그인 탭이 있으면 그 탭, 없으면 멈춘 탭이다
 */
public record LoginCardState(String site, String siteName, LoginStep step, List<String> fields, String notice, String tab) {

    public LoginCardState {
        fields = List.copyOf(fields);
    }
}
