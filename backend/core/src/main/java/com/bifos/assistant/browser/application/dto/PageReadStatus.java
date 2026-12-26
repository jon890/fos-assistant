package com.bifos.assistant.browser.application.dto;

/** 탭 하나를 읽은 결과의 종류다(docs/features/browser/agent-browser/design.md 의 「PR2 페이지 읽기」). */
public enum PageReadStatus {
    /** 읽었다. */
    OK,
    /** 브라우저가 꺼져 있다. 켜지 않는다. */
    BROWSER_STOPPED,
    /** 지금 목록에 없는 탭이다. 다른 작업이 쥐었거나 넘기기 카드가 지키는 탭도 여기 든다. */
    UNKNOWN_TAB,
    /** 공개 웹 주소가 아니다. 붙지 않는다. */
    NON_PUBLIC_ADDRESS,
    /** 읽는 사이 다른 페이지로 갔다. 읽은 것을 버린다. */
    PAGE_CHANGED,
    /** 그 주소에 접속하지 못해 Chrome 오류 화면({@code chrome-error://})이 떴다. 이름 풀이 실패, 연결 거부, 인증서 오류, 끝나지 않는 리다이렉트가 여기 든다. */
    PAGE_UNREACHABLE,
    /** 비밀번호 칸이 아닌 비밀 칸(사용자가 넣은 인증번호, 카드 칸)에 값이 있거나 비밀 칸을 검사하지 못한 화면이 끼워져 있어 사진을 찍지 않았다(「PR4 화면 사진」). */
    SECRET_VISIBLE,
    /** 사진이 상한보다 커서 버렸다. */
    TOO_LARGE,
    /** 사이트가 확인 창을 띄워 답을 기다린다. 사람이 답하기 전에는 읽을 수 없다. */
    DIALOG_OPEN,
    /** 앞 화면이 보낸 이동이 아직 응답을 기다려 아무것도 하지 못했다. 양식 제출일 수 있어 서비스가 끊지 않았다. */
    PAGE_WAITING
}
