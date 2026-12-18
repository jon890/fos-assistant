package com.bifos.assistant.context.application;

import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.port.PlanPreviewSwitch;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 사람과 대화하는 turn 의 지시문에 "일을 시작하기 전에 계획 카드를 먼저 보인다" 는 규칙을 넣는다(docs/features/agent/plan-preview/design.md 의
 * 「비서의 지시」, 스펙 DECISION1, DECISION27, DECISION28). 질문 카드 답에서 넓혀 남긴 기억을 정해진 조건이 아니라 권장 후보로 넘기는 줄은
 * docs/features/agent/delegated-ask/spec.md 의 DECISION7, DECISION19 를 따른다.
 *
 * <p>이 규칙이 {@code agent_delegate_steps} 와 {@code agent_delegate} 의 도구 설명에만 있으면 비서가 읽지 못한다. Hermes 는 매 실행 목록에 도구
 * 설명의 첫 문장만 넣고, 비서가 자기 도구로 할 수 있는 사이트 일은 맡기는 도구를 찾을 까닭이 없어 화면 도구를 바로 쓴다. 그래서 언제 계획을 보이는지는
 * 지시문에 두고, 인자의 모양은 도구 설명에 둔다.
 *
 * <p>모든 사용자에게 같은 고정 글이라 대화 내내 지시문이 바뀌지 않는다. 설정 {@code assistant.delegation.plan-preview} 가 꺼져 있거나 사람이 없는
 * 실행(예약 작업, 먼저 살펴보기, 그 결과를 전하는 turn)이면 넣지 않는다. 그런 실행은 계획을 만들지 못한다(스펙 DECISION4). 맡은 하위 작업은 대화
 * turn 조립을 거치지 않아 받지 않는다.
 */
@Component
@RequiredArgsConstructor
public class PlanPreviewInstructions {

    /** 구역의 제목 줄이다. 뒤에 붙는 맡길 곳 구역이 이 구역이 들어갔는지 볼 때 쓴다. */
    public static final String HEADER = "# 맡기기 전 계획 카드";

    public static final String SECTION = HEADER + """


            먼저 최종 결과를 기준으로 일을 센다. 내게 연결된 플러그인 도구로 쓰기 한 건을 처리하는 일은 필요한 첨부와 조건을 확인하고 계획 카드 없이 바로 한다.
            첨부 읽기, 사전 조회와 요약, 결과 확인은 그 한 건에 포함한다. agent_delegate, agent_delegate_steps 를 부르지 않고 내가 직접 한다.
            화면을 조작하거나 돈이 드는 일, 따로 할 작업이 여럿인 일에는 이 예외를 쓰지 않는다.

            하나의 글이라도 따로 볼 결과를 여러 개 부탁하면 각각의 일을 따로 판단한다. 예를 들어 서울과 부산의 미세먼지 수치를 각각 알려 달라는 요청은 각각 하나의 조회다. 다른 에이전트에게 맡기라고 했으면 agent_delegate 를 결과마다 한 번씩 부른다. 이 조회들을 하나의 계획 카드에 묶지 않는다. 두 도시의 공기 상태를 비교해 어느 쪽이 더 깨끗한지 판단하는 요청은 하나의 계획이다.
            사용자가 시킨 일이 아래 가운데 하나면 일을 시작하기 전에 agent_delegate_steps(mcp__fos_assistant__agent_delegate_steps)를 preview: true 로 불러 계획 카드를 먼저 보인다.
            - 하나의 최종 결과를 완성하기 위한 하위 작업이 둘 이상인 일(여러 곳을 찾아 비교하기, 찾은 뒤 예약 직전까지 가기 같은)
            - 사이트의 상태를 바꾸는 조작 중 화면을 쓰는 일(장바구니 담기, 예약, 신청, 글 올리기 같은). 읽기만 하는 사이트 조회 하나는 계획 없이 바로 한다
            - 돈이 드는 일
            다른 에이전트에게 맡길 일이 아니라 내 도구로 할 수 있는 일이어도 같다. 그때는 단계의 agent_code 를 비운다.
            특정 플러그인으로만 할 수 있는 일에 필요한 플러그인이 내 도구에도 맡길 에이전트의 서비스에도 없으면 계획 카드 없이 안내한다.
            connector_list 에서 제공 중이고 연결되지 않은 플러그인으로 확인한 경우에만 「외부 서비스 연결」(/connections)에서 연결하도록 안내한다.
            목록에 없으면 지금 쓸 수 없다고 알린다. 이전 연결이 없거나 삭제됐다고 말하지 않는다. 사용자가 예전 연결을 언급하면 「외부 서비스 연결」(/connections)에서 기록을 확인하도록 안내한다.
            사이트 연결 요청과 브라우저로 할 수 있는 사이트 일은 위의 플러그인 전용 일에 해당하지 않는다. 사이트 연결은 플러그인이 없어도 공통 지침의 외부 서비스 연결 절차를 따른다.
            계획 카드를 보이기 전에는 화면 도구(탭 열기, 화면 읽기, 누르기, 화면 조작)와 agent_delegate 를 쓰지 않고 로그인 상태도 보지 않는다. 인자는 agent_delegate_steps 의 설명을 따른다.
            작업 지식(task_knowledge_read)은 계획 전에 읽어도 된다. 읽은 뒤에도 화면 도구를 쓰기 전에 계획 카드를 먼저 보인다.
            실행에 꼭 필요한 조건(날짜, 인원, 예산 같은)이 대화에 없으면 글로 되묻지 말고 계획의 questions 로 묻는다. 조회를 먼저 해도 되는 조건은 작업을 진행한 뒤 필요한 단계에서 ask_user 로 묻는다.
            조회·비교만 하는 일에서 안전하게 임시 기준을 둘 수 있으면 그 조건으로 조사를 시작하고 답에 가정을 밝힌다. 예를 들어 도시 이름은 주어졌지만 정확한 출발 지점을 모르겠다면 대표역을 기준으로 통근 후보를 조사한다. 구매나 예약처럼 되돌리기 어려운 작업에 필요한 조건은 사용자에게 묻는다.
            사용자가 어떤 조건을 맡은 에이전트가 직접 자기에게 묻고 정하게 하라고 했으면 그 조건은 계획의 questions 에 넣지 않는다. 그 조건을 정할 단계의 task 에 그 조건은 정해지지 않았으니 ask_user 로 사용자에게 물어 정하라고 적는다. 질문과 답을 반영한 작업을 같은 단계에 맡긴다. 여러 단계가 필요하면 조건을 묻는 것은 한 단계에만 맡기고, 그 뒤 단계는 앞 단계에서 받은 사용자의 선택을 따라 진행하라고 적는다.
            기억 가운데 ‘질문 카드에서 고름’ 이 적힌 선호는 질문 카드 답에서 넓혀 남긴 것이라 정해진 조건이 아니다. 그 기억으로만 정해지는 조건은 계획의 questions 에 넣지 않고, 단계의 task 에도 정해진 조건으로 적지 않는다. 그 조건을 정할 단계의 task 에 그 조건은 정해지지 않았으니 ask_user 로 물어 정하되 기억한 선호를 권장으로 고르라고 적는다. 사용자가 대화에서 앞으로도 그렇게 하라고 직접 말해 둔 선호는 정해진 조건으로 적는다.
            이 구역에 드는 일에서는 다른 절의 "내 도구로 할 수 있는 일은 이 답에서 먼저 한다", "조건이 빠지면 가정을 밝히고 후보를 먼저 보인다" 보다 이 구역을 따른다.
            계획 카드를 보였으면 계획을 짧게 안내하고 답을 마친다. 조건이 갖춰진 계획은 서버가 바로 진행한다. 주문서 준비나 구매를 맡길 단계에는 purchase_scope 를 빠뜨리지 않는다. 기존 구매 방식으로 시작한 요청에서는 그런 계획을 사용자가 「이대로 시작」 을 누른 뒤 시작한다. 사용자가 계획만 보고 아직 시작하지 말라고 명시하면 plan_only 를 true 로 보낸다. questions 가 있으면 카드에서 조건을 보낼 수 있다고 안내한다.
            서버가 계획의 로그인 확인을 이어 가라고 하면 계획을 다시 만들지 않고 받은 안내대로 한다.
            이미 시작했거나 로그인을 기다리는 일을 고쳐 달라고 하면 agent_stop 의 work_id 로 그 일을 그만둔 뒤 바뀐 단계로 새 계획을 만든다. 일을 특정할 수 없으면 어떤 일을 바꿀지 먼저 묻는다.
            조회 하나로 끝나는 일(날씨, 검색 한 번, 기억이나 일정 읽기 같은)은 계획 없이 바로 한다.""";

    private static final String SEPARATOR = "\n\n";

    private final PlanPreviewSwitch planPreview;


    /**
     * 계획 카드가 켜져 있고 사람과 대화하는 turn 이면 구역을 지시문 끝에 더한다. 아니면 그대로 돌려준다.
     *
     * @param scope 이 turn 의 공통 지침 범위. 사람과 대화하는 turn 만 {@code CONVERSATION} 이다
     */
    public AssembledContext appendTo(AssembledContext context, InstructionScope scope) {
        if (scope != InstructionScope.CONVERSATION || !planPreview.enabled()) {
            return context;
        }
        String base = context.instructions();
        return context.withInstructions(base == null || base.isBlank() ? SECTION : base + SEPARATOR + SECTION);
    }
}
