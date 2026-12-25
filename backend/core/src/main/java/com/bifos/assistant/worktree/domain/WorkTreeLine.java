package com.bifos.assistant.worktree.domain;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.worktree.domain.type.WorkTreeColumn;
import com.bifos.assistant.worktree.domain.type.WorkTreeKind;
import com.bifos.assistant.worktree.domain.type.WorkTreeWait;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/**
 * 비서에게 주는 작업 한 줄의 글(평서체)이다. 화면 글(해요체)은 웹이 같은 구조에서 만든다(docs/features/agent/work-tree/design.md 의 「지금 단계」,
 * DECISION10).
 *
 * <p>제목과 지금 단계 한 줄, 열쇠만 담는다. 맡은 에이전트의 중간 안내 글과 질문 글은 담지 않는다. 바깥 글이 섞일 수 있고 turn 마다 바뀌어 지시가 자주 달라지기
 * 때문이다. 질문 글은 「카드에서 답을 기다리는 질문」 구역이 따로 준다.
 *
 * @param column 열
 * @param kind 종류
 * @param bigWork 하위 작업을 나눈 큰 작업 카드다
 * @param title 제목. 없으면 null 이라 종류 이름만 쓴다
 * @param waitFor 사람이 할 일. 진행 중이면 null
 * @param need 넘기기 종류. 넘기기를 기다릴 때만 찬다. 로그인과 연결만 글이 달라 그 밖은 모르는 종류와 같다
 * @param label 기다리는 것의 이름(승인 제목, 플러그인 이름, 기다리는 하위 작업 이름). 없으면 null
 * @param refusal 확인하지 않은 실행하지 못한 승인의 까닭 코드. 없으면 null
 * @param retry 그 승인을 다시 시도할 수 있다
 * @param done 큰 작업의 끝난 하위 작업 수. 없으면 null
 * @param total 큰 작업의 전체 하위 작업 수. 없으면 null
 * @param due 할 일의 기한(서비스 시간대). 없으면 null
 * @param progress 진행 중 카드의 플러그인 도구 이름(서비스 이름과 도구 제목). 없으면 null
 * @param key 조회 도구에 넘기는 작업 열쇠
 */
public record WorkTreeLine(
    WorkTreeColumn column,
    WorkTreeKind kind,
    boolean bigWork,
    String title,
    WorkTreeWait waitFor,
    HandoffNeed need,
    String label,
    String refusal,
    boolean retry,
    Integer done,
    Integer total,
    LocalDateTime due,
    String progress,
    String key) {


    /** 제목과 이름을 한 줄에 넣을 때의 글자 수 상한이다. 넘치면 자르고 말줄임표를 붙인다. */
    static final int TEXT_LIMIT = 80;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M월 d일");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

    /** 예: {@code - [대기] 두유 주문(맡긴 일): 승인을 기다린다. 결제하기 key=task:812} */
    public String text() {
        StringBuilder line = new StringBuilder("- [").append(column == WorkTreeColumn.WAITING ? "대기" : "진행 중").append("] ");
        String name = kindName();
        String shown = oneLine(title);
        line.append(shown != null ? shown : name).append('(').append(name);
        if (total != null && done != null) {
            line.append(", ").append(total).append("개 중 ").append(done).append("개 끝남");
        }
        if (due != null) {
            line.append(", 기한 ").append(DAY.format(due));
            if (!due.toLocalTime().equals(LocalTime.MIDNIGHT)) {
                line.append(' ').append(TIME.format(due));
            }
        }
        line.append(')');
        String state = state();
        if (state != null) {
            line.append(": ").append(state);
        }
        return line.append(" key=").append(key).toString();
    }


    private String kindName() {
        return switch (kind) {
            case TASK -> bigWork ? "큰 작업" : "맡긴 일";
            case FOLLOW_UP -> "할 일";
            case APPROVAL -> column == WorkTreeColumn.WAITING ? "승인할 일" : "승인한 일";
            case HANDOFF -> need == HandoffNeed.LOGIN ? "로그인할 일" : need == HandoffNeed.CONNECTION ? "연결할 일" : "내 브라우저에서 할 일";
            case ASK -> "답할 질문";
        };
    }


    /** 지금 단계 한 줄이다. 할 일과 답할 질문은 제목이 곧 할 일이라 없다. */
    private String state() {
        if (column == WorkTreeColumn.RUNNING) {
            if (kind == WorkTreeKind.APPROVAL) {
                return "실행하는 중";
            }
            String doing = oneLine(progress);
            return doing != null ? doing : "하는 중";
        }
        if (waitFor == null || waitFor == WorkTreeWait.FOLLOW_UP || kind == WorkTreeKind.ASK) {
            return null;
        }
        String waiting = switch (waitFor) {
            case APPROVAL -> refusal == null ? "승인을 기다린다"
                : retry ? "승인했지만 실행하지 못해 사용자가 다시 시도하거나 닫기를 기다린다" : "정책상 실행할 수 없어 사용자가 닫기를 기다린다";
            case HANDOFF -> need == HandoffNeed.LOGIN ? "로그인을 기다린다"
                : need == HandoffNeed.CONNECTION ? "서비스 연결을 기다린다" : "사용자가 내 브라우저에서 할 일을 기다린다";
            case ASK -> "질문에 답을 기다린다";
            case FOLLOW_UP -> null;
        };
        // 맡긴 일 안의 질문은 이름 자리에 질문 글이 올 수 있어 덧붙이지 않는다. 승인과 넘기기 카드는 이름이 곧 제목이다
        String named = kind == WorkTreeKind.TASK && waitFor != WorkTreeWait.ASK ? oneLine(label) : null;
        return named == null ? waiting : waiting + ". " + named;
    }


    /** 줄바꿈과 겹친 공백을 하나로 접고 상한에서 자른다. 비었으면 null 이다. */
    static String oneLine(String text) {
        if (text == null) {
            return null;
        }
        String folded = text.replaceAll("\\s+", " ").strip();
        if (folded.isEmpty()) {
            return null;
        }
        return folded.codePointCount(0, folded.length()) <= TEXT_LIMIT
            ? folded
            : folded.substring(0, folded.offsetByCodePoints(0, TEXT_LIMIT)) + "…";
    }
}
