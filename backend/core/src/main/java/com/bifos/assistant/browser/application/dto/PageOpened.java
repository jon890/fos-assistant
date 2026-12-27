package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import com.bifos.assistant.browser.domain.BrowserWindow;

/**
 * 비서 도구가 지금 화면을 그 주소로 보낸 결과다.
 *
 * @param tab 간 창의 번호와 도착 주소
 * @param dialogs 떠난 화면에서 만난 창. 글은 사이트가 쓴 것이다
 */
public record PageOpened(BrowserWindow tab, PageDialogs dialogs) {
}
