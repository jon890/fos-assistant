package com.bifos.assistant.mcp.tool.task.application.dto;

import java.util.List;

/**
 * 예약 작업 도구가 받은 칸이다. 만들기는 이름, 지시, 시각 하나가 차 있고, 고치기는 받은 칸만 차 있다. 빈 칸은 null 이다.
 *
 * @param cron 표준 5필드 cron
 * @param fireAt {@code 2026-11-21T07:00} 꼴의 시간대 없는 시각
 * @param notifyPolicy {@code always}, {@code on_failure}, {@code never}
 * @param startText 이 작업이 남긴 할 일에서 "지금 하기" 를 누르면 사용자 메시지로 보낼 글. 고칠 때 빈 글이면 지운다
 * @param watch 조건 지켜보기로 만드는가. 고치기에서는 늘 거짓이다
 * @param requestQuotes 지켜보기의 처음 부탁이나 바뀐 조건을 그대로 인용한 글. 빈 목록이면 서버가 사용자의 이번 글을 붙인다
 * @param dropRequestIds 고치기에서 저장한 부탁 가운데 뺄 메시지 번호. 없으면 빈 목록
 * @param baseHash 고치기에서 {@code task_read} 로 읽은 작업의 지문. 지시문이나 쓸 곳을 바꿀 때 꼭 있어야 한다
 * @param endDate {@code 2027-01-10} 꼴의 종료일. 고칠 때 빈 글이면 지우고, null 이면 그대로 둔다
 * @param writeTarget 묻지 않고 써도 되는 곳. 없으면 null 이고 고칠 때는 그대로 둔다
 */
public record TaskToolInput(String title, String instruction, String cron, String fireAt, String notifyPolicy, String startText, boolean watch,
    List<String> requestQuotes, List<Long> dropRequestIds, String baseHash, String endDate, TaskWriteTarget writeTarget) {


    /** 이름 글자 수 상한이다. 화면의 작업 이름과 같다. */
    public static final int TITLE_MAX = 100;
    /** 지시문 글자 수 상한이다. 화면의 작업 지시와 같다. */
    public static final int INSTRUCTION_MAX = 8000;
    /** 지켜보기 한 번에 인용하는 글 수의 상한이다. */
    public static final int QUOTES_MAX = 3;
    /** 지켜보기 하나에 저장하는 부탁 메시지 수의 상한이다. */
    public static final int REQUESTS_MAX = 10;
    /** 할 일의 시작 글 글자 수 상한이다. */
    public static final int START_TEXT_MAX = 300;

    /** 종료일의 꼴이다. */
    public static final String DATE = "^\\d{4}-\\d{2}-\\d{2}$";

    public TaskToolInput {
        requestQuotes = List.copyOf(requestQuotes);
        dropRequestIds = List.copyOf(dropRequestIds);
    }


    /** 쓸 곳을 정하지 않은 칸이다. */
    public TaskToolInput(String title, String instruction, String cron, String fireAt, String notifyPolicy, String startText, boolean watch,
        List<String> requestQuotes, List<Long> dropRequestIds, String baseHash, String endDate) {
        this(title, instruction, cron, fireAt, notifyPolicy, startText, watch, requestQuotes, dropRequestIds, baseHash, endDate, null);
    }


    /** 조건 지켜보기가 아닌 작업의 칸이다. */
    public TaskToolInput(String title, String instruction, String cron, String fireAt, String notifyPolicy, String startText) {
        this(title, instruction, cron, fireAt, notifyPolicy, startText, false, List.of(), List.of(), null, null);
    }
}
