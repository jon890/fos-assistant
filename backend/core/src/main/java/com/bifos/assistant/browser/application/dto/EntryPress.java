package com.bifos.assistant.browser.application.dto;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 간편인증 화면을 여는 항목을 대신 누른 결과다(docs/features/connectors/chat-service-connection/design.md 의 「PR8c 여는 항목 대신 누르기」).
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum EntryPress {
    /** 눌렀고, 끊은 이동과 닫은 창이 없으며 누른 뒤의 주소가 같은 사이트다. 비서가 화면을 다시 읽는다. */
    OPENED(true),
    /** 눌렀지만 승인 주소나 다른 사이트, 새 창으로 가려 했거나 누른 뒤의 주소가 경계 밖이다. 원격 화면으로 넘긴다. */
    LEFT(true),
    /** 눌렸는지 모른다. 서비스에 닿지 못했거나 누르기가 시간 안에 끝나지 않았다. 원격 화면으로 넘긴다. */
    UNSURE(true),
    /** 누르지 않았다. 화면이 달라졌거나 서비스가 거절했거나 이 동작이 없는 브라우저다. 원격 화면으로 넘긴다. */
    NOT_PRESSED(false),
    /** 사람이 「직접 할게요」 로 브라우저를 쥐고 있어 누르지 않았다. */
    TAKEN(false),
    /** 누르는 사이 사람이 가져갔다. 눌렸을 수 있다. */
    TAKEN_AFTER(true);


    /** 눌렸을 수 있는가. 참이면 그 탭에서 다시 누르지 않는다. */
    private final boolean mayHavePressed;
}
