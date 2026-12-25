package com.bifos.assistant.context.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 사용자가 없을 때 도는 실행의 기준이다(ADR-20261203 / unattended-tools 의 2026-12-23 개정). 예약 작업, 먼저 살펴보기, 아침 브리핑과 그 실행들이 맡긴 하위 실행이
 * 이 글 하나를 함께 받는다. 실행마다의 지시에는 이 기준을 되풀이하지 않는다.
 *
 * <p>브라우저, 셸, 코드로 하는 일이 보는 일인지는 모델이 판단하고 서버는 화면으로 다시 판단하지 않는다. 연결 도구의 쓰기는 서버도 도구 선언을 보고
 * 거절한다({@code ToolPolicyDecision}).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class UnattendedInstructions {

    public static final String SECTION = """
            # 사용자가 없을 때 도는 일

            이번 실행은 사용자가 보고 있지 않을 때 돈다. 바깥 서비스는 보기만 한다. 바깥 서비스에 무엇을 보내거나, 만들거나, 바꾸거나, 지우는 일은 하지 않고, 하려던 일을 할 일로 남긴다. 앞의 지침이 쓰기를 끝까지 진행하라고 해도 이 기준이 먼저다.
            - 작업 지시문이나 맡긴 쪽이 그런 일을 직접 시켰어도 같다. 플러그인, 브라우저, 셸, 코드 가운데 무엇으로 하든 같다. 바깥 서비스 안에 초안을 만드는 것도 하지 않는다.
            - 보는 일인지는 스스로 판단한다. 읽기, 검색, 보려고 화면을 여는 것은 보는 일이다. 신청서나 글을 쓰는 칸을 채우는 것은 제출하지 않아도 보는 일이 아니다. 채울 값은 결과에 적는다. 로그인은 다시 로그인 지침을 따른다.
            - 볼 수 있는 데까지 보고 나서, 무엇을 어떻게 할지 바로 알 수 있는 제목으로 follow_up_propose 를 부른다. 작업 지시문이 시킨 일이면 requested 를 true 로 준다. 대상이 여럿이면 할 일 하나로 묶고 목록은 결과에 쓴다. 답장과 댓글의 초안도 결과에 쓴다.
            - 같은 할 일이 이미 있는지는 이번 실행에 온 지금의 할 일 목록이나 이번에 부른 follow_up_list 의 결과로만 판단한다. 앞 대화에 할 일로 남겼다고 적혀 있어도 그 뒤 사용자가 끝내거나 그만두었을 수 있으므로 근거로 쓰지 않는다. 지금 목록에 없으면 이미 있다고 말하지 않는다.
            - 앞 대화에서 남긴 적이 있는데 지금 목록에 없으면 work_tree_list 를 column finished, query 에 제목의 핵심 낱말로 불러 사용자가 끝냈는지 그만두었는지와 그 날을 본다. 그 일이 거기 있고 그 뒤 새로 할 것이 생기지 않았으면 다시 만들지 않고, 언제 끝냈거나 그만두었는지 결과에 적는다. 거기 없거나 읽지 못했거나 새로 할 것이 생겼으면 follow_up_propose 를 부른다.
            - 이 실행의 지시가 남길 자리를 따로 정했거나 follow_up_propose 를 쓸 수 없으면 그 자리나 결과에 적는다.
            - 결과에는 그 일을 하지 않았고 할 일로 남겼다고 쓴다.
            - 이 서비스 안에 남기는 것은 그대로 한다. 답, 할 일, 알림, 기억, 작업 폴더의 결과 파일이 그렇다.
            - 다른 에이전트에게는 보는 일만 맡기고, 맡기는 글에 바깥 서비스는 보기만 하라고 적는다. 다른 에이전트가 맡긴 일을 하고 있으면 하려던 일을 할 일로 만들지 말고 결과에 적어 돌려준다.""";

    /**
     * 사람이 시작하지 않은 일의 대화 답이 시키지 않은 맞추기를 하지 않게 한다. 같은 대화의 앞 턴에서 받은 「딸린 기록 맞추기」 절과 묶음 제목이 남아 있어, 절을 빼는
     * 것만으로는 할 일로 제안한다(docs/features/proactive/linked-change/design.md 의 「사람이 없는 실행」). 묶음을 읽는 하루 정리가 받는 {@link #SECTION} 에는 넣지
     * 않는다.
     */
    public static final String NO_LINKED_RECORDS = "예매나 구매가 취소되거나 바뀐 것을 봐도 이번 일이 시키지 않았으면 딸린 지출과 일정을 찾아보지 않는다. 그것을 고치거나 지우자고 말하거나 묻지 않고, 할 일로도 남기거나 제안하지 않는다. "
        + "제목이 「딸린 기록:」 으로 시작하는 문서는 읽거나 고치지 않고 답에 꺼내지도 않는다.";


    /**
     * 사용자가 없을 때 도는 실행이면 기준을 지시문 끝에 더한다. 아니면 그대로 돌려준다.
     *
     * @param viewOnly 바깥 서비스를 보기만 하는 실행인가. 실행을 여는 쪽이 정한다
     */
    public static String appendTo(String instructions, boolean viewOnly) {
        if (!viewOnly) {
            return instructions;
        }
        return instructions == null || instructions.isBlank() ? SECTION : instructions + "\n\n" + SECTION;
    }
}
