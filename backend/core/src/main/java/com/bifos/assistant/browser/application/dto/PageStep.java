package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.BrowserFileLink.UploadFile;
import java.util.List;

/**
 * 승인한 화면 묶음 조작의 한 단계다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」, docs/features/browser/profile-browser-sync/design.md
 * 의 「두 번째 PR 문단 나눔과 고르기」).
 *
 * @param ref 읽기 결과의 요소 번호
 * @param action 할 동작
 * @param text 넣을 글. 글자 넣기가 아니면 빈 글이다. {@code \n} 은 칸 종류마다 다르게 넣는다
 * @param option 고를 선택지의 이름. 고르기가 아니면 빈 글이다
 * @param files 파일 칸에 넣을 파일. 파일 올리기가 아니면 비어 있다
 */
public record PageStep(String ref, Action action, String text, String option, List<UploadFile> files) {

    public PageStep(String ref, Action action, String text, String option) {
        this(ref, action, text, option, List.of());
    }


    /** 단계의 동작이다. */
    public enum Action {
        CLICK,
        TYPE,
        SELECT,
        /** 파일 칸이나 파일을 고르는 창을 여는 단추에 파일을 넣는다. 한 번에 이 단계 하나만 한다. */
        UPLOAD
    }


    public static PageStep click(String ref) {
        return new PageStep(ref, Action.CLICK, "", "");
    }


    public static PageStep type(String ref, String text) {
        return new PageStep(ref, Action.TYPE, text, "");
    }


    public static PageStep select(String ref, String option) {
        return new PageStep(ref, Action.SELECT, "", option);
    }


    public static PageStep upload(String ref, List<UploadFile> files) {
        return new PageStep(ref, Action.UPLOAD, "", "", List.copyOf(files));
    }


    /** 글자 넣기인가. */
    public boolean typing() {
        return action == Action.TYPE;
    }
}
