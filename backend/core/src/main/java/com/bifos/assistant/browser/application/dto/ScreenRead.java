package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserScreenLink.PageDialogs;
import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 브라우저 서비스가 지금 화면에서 읽거나 찍은 결과다.
 *
 * @param tabId 서비스가 고른 지금 화면의 탭 번호. 서비스가 창을 고르기 전에 끝났으면 null 이다. 비서 도구에 내보내지 않고 뒤따르는 조작과 기록에만 쓴다
 * @param read 읽기나 사진의 결과
 * @param connectorId 지금 화면이 플러그인이 맡는 사이트라 서비스가 거절했으면 그 플러그인 번호. 아니면 null 이다
 * @param documentUrl 읽은 문서의 주소. 뒤따르는 조작이 같은 문서인지 서비스에 알릴 때 쓴다. 비서 도구에는 {@code PageLinks} 가 정리한 주소만 내보낸다. 읽지 못했으면 빈 글이다
 * @param documentOpened 읽은 문서가 열린 시각. 읽기 식이 준 글 그대로다. 읽지 못했으면 빈 글이다
 * @param loginContext 입력값과 동시에 읽은 값 없는 로그인 판단용 화면. 비서 도구에 내보내지 않는다
 * @param dialogs 읽는 동안 만난 창. 글은 사이트가 쓴 것이다
 * @param textRest 잘린 글을 이어 읽는 데 쓰는 값
 * @param unreadFrames 화면에 보이는데 읽지 못한 끼워진 화면. 없으면 빈 목록이다
 */
public record ScreenRead(String tabId, PageRead read, String connectorId, String documentUrl, String documentOpened, JsonNode loginContext,
    PageDialogs dialogs, TextRest textRest, List<UnreadFrames> unreadFrames) {

    /**
     * 잘린 글의 나머지다.
     *
     * @param next 다음에 읽을 위치. 이어 줄 글이 없으면 빈 글이다
     * @param restarted 이어 읽으려 했지만 화면이 달라져 처음부터 다시 준 글인가
     * @param changed 이어 줬지만 처음 읽은 뒤 화면의 일부 줄이 바뀌었는가. 글은 처음 읽은 때의 것이다
     * @param before 나눠 준 글 바로 앞의 짧은 글. 나눈 자리에 걸린 값을 찾는 데만 쓰고 비서 도구에 내보내지 않는다
     * @param after 나눠 준 글 바로 뒤의 짧은 글. {@code before} 와 같게 쓴다
     */
    public record TextRest(String next, boolean restarted, boolean changed, String before, String after) {


        public static final TextRest NONE = new TextRest("", false, false);
        /** 서비스가 만드는 위치의 모양이다. */
        private static final Pattern PLACE = Pattern.compile("[0-9a-f]{8}-[1-9][0-9]{0,6}");

        public TextRest(String next, boolean restarted, boolean changed) {
            this(next, restarted, changed, "", "");
        }


        /** 앞뒤 글은 화면 글이라 내지 않는다. */
        @Override
        public String toString() {
            return "TextRest[next=" + next + ", restarted=" + restarted + ", changed=" + changed + "]";
        }


        public static boolean isPlace(String text) {
            return PLACE.matcher(text).matches();
        }
    }


    public ScreenRead(String tabId, PageRead read, String connectorId, String documentUrl, String documentOpened, JsonNode loginContext,
        PageDialogs dialogs) {
        this(tabId, read, connectorId, documentUrl, documentOpened, loginContext, dialogs, TextRest.NONE, List.of());
    }


    public ScreenRead(String tabId, PageRead read, String connectorId, String documentUrl, String documentOpened) {
        this(tabId, read, connectorId, documentUrl, documentOpened, null, PageDialogs.NONE);
    }


    public ScreenRead with(PageDialogs met) {
        return new ScreenRead(tabId, read, connectorId, documentUrl, documentOpened, loginContext, met, textRest, unreadFrames);
    }


    public ScreenRead(String tabId, PageRead read, String connectorId) {
        this(tabId, read, connectorId, "", "");
    }


    public static ScreenRead failed(PageReadStatus status) {
        return new ScreenRead(null, PageRead.failed(status), null);
    }
}
