package com.bifos.assistant.browser.login.domain;

import java.util.List;
import java.util.Optional;

/**
 * 승인 읽기 식({@code browser/login-screen.js})이 읽은 로그인 탭 한 장이다(docs/features/browser/in-chat-login/design.md 의 「PR6 승인 화면
 * 읽기」, 설계 DECISION23). 승인 안내 문장, 남은 초, 시간 지남, 승인 패널 단추와 화면 조건의 재료만 있고 칸 값과 화면 전체 글은 없다.
 *
 * @param remaining 화면의 남은 초. 못 찾았으면 null 이다
 * @param clickables 보이는 누를 수 있는 요소 수
 * @param writing 보이는 글쓰기 칸({@code textarea}, {@code contenteditable}, 파일 칸)이 있는가
 * @param textInput 보이는 글자 칸이 있는가
 */
public record ApprovalScreen(
    double timeOrigin, List<String> guide, Integer remaining, boolean expired, List<Button> buttons, int clickables, boolean writing,
    boolean textInput) {


    /** 승인 화면으로 보는 누를 수 있는 요소 수의 상한이다. 측정해 보지 않은 첫 값이고 배포 뒤 사람 계정 확인에서 고친다. */
    public static final int MAX_CLICKABLES = 40;

    public ApprovalScreen {
        guide = List.copyOf(guide);
        buttons = List.copyOf(buttons);
    }


    /** 승인 패널 안의 단추다. {@code n} 은 그 문서의 누를 수 있는 요소 차례, {@code resend} 는 다시 보내는 단추인지다. */
    public record Button(int n, String label, boolean resend) {
    }


    /** 화면이 작다. 로그인 뒤 같은 주소에 머무는 화면(글쓰기 칸, 많은 단추)을 승인 화면으로 읽지 않게 한다. */
    public boolean small() {
        return clickables <= MAX_CLICKABLES && !writing && !textInput;
    }


    /**
     * 승인 화면인가(스펙 DECISION62). 화면이 작고 남은 시간이나 승인 안내를 찾았을 때다. 앞서 승인 화면을 본 진행 기록({@code seen})이면 시간 지남
     * 문장만 찾아도 된다.
     */
    public boolean approval(boolean seen) {
        return small() && (remaining != null || !guide.isEmpty() || (seen && expired));
    }


    /** 같은 번호와 글의 패널 단추다. */
    public Optional<Button> button(int n, String label) {
        return buttons.stream().filter(button -> button.n() == n && button.label().equals(label)).findFirst();
    }
}
