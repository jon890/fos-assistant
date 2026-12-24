package com.bifos.assistant.context.application;

import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.port.PlanPreviewSwitch;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 사람과 대화하는 turn 의 지시문에 일을 나눠 맡기는 길을 넣는다(docs/features/agent/plan-preview/design.md 의 「비서의 지시」, 스펙 DECISION33 의
 * 2026-12-18 개정). 계획을 승인받는 절차는 없다. 나눌지, 먼저 살펴볼지, 무엇을 물을지는 모델이 정하고, 여기에는 길과 그 길의 조건만 적는다.
 *
 * <p>이 글이 {@code agent_delegate_steps} 의 도구 설명에만 있으면 비서가 읽지 못한다. Hermes 는 매 실행 목록에 도구 설명의 첫 문장만 넣는다. 인자의
 * 모양은 도구 설명에 둔다.
 *
 * <p>모든 사용자에게 같은 고정 글이라 대화 내내 지시문이 바뀌지 않는다. 설정 {@code assistant.delegation.plan-preview} 가 꺼져 있거나 사람이 없는
 * 실행(예약 작업, 먼저 살펴보기, 그 결과를 전하는 turn)이면 넣지 않는다. 그런 실행은 계획을 만들지 못한다(스펙 DECISION4). 맡은 하위 작업은 대화
 * turn 조립을 거치지 않아 받지 않는다.
 */
@Component
@RequiredArgsConstructor
public class PlanPreviewInstructions {

    private static final String PURCHASE = AgentExecution.LAST_CHOICE_INTAKE
        ? "구매 조회, 주문서 준비, 구매 요청은 외부 화면이나 내역을 읽기 전에 agent_delegate_steps 의 단계에 purchase_scope 를 적어 맡긴다. "
            + "BUY 단계에는 사용자가 말한 살 사이트의 도메인을 purchase_sites 에 꼭 적고, 비서가 떠올린 사이트는 적지 않는다. 결과에 purchase_reach 가 있으면 그 instruction 을 따라 맡겼다는 답에 한 문장을 넣는다. "
            + "구매 한 건의 후보 비교부터 결제 확인까지는 하나의 BUY 단계로 맡긴다. 후보 비교와 구매를 별도 LOOKUP, BUY 단계로 나누면 뒤 단계에는 구매 권한이 없다. "
            + "예산이나 상품 옵션을 정하지 않았어도 후보 탐색부터 시작한다. 사용자가 정하지 않은 상품이나 포장 단위를 계획에서 미리 확정하지 않는다. "
            + "추천을 맡길 때 task 에 비교 절차를 반드시 적는다. 생필품처럼 반복 구매하는 상품은 담당이 실제 주문 내역을 먼저 찾아 정확한 이전 상품과 구성을 확인한다. "
            + "이전 상품의 현재 가격과 다른 포장 단위·묶음도 비교하고 상품 상세의 실제 배송비, 쿠폰과 적립 조건을 읽는다. 처음 사는 상품은 실제 리뷰 수, 평점과 후기 내용을 읽는다. "
            + "검색에 더 나은 단위 가격이나 혜택을 내건 구성은 실제 상세를 열어 확인한다. 첫 후보가 구매 가능하다는 이유만으로 비교를 끝내라고 하지 않는다. "
            + "새 비교 요청이면 이번 질문에 정하지 않은 이전 작업의 상품명, 맛, 포장 단위를 필수 조건으로 옮기지 않는다. 실제 구매 내역은 비교 기준으로 쓰고 단순 취소나 만료로 후보를 제외하지 않는다. "
            + "이전 별도 작업의 취소나 일반 화면 조작 실패만으로 새 비교 요청에서 실제 상품 상세의 확인을 생략하라고 지시하지 않는다. 확인된 사이트 접근 제한과 사람 확인은 그대로 따른다. "
            + "구매 담당에게 이번 사용자 질문 원문을 서버가 직접 전달한다. known 에는 이번 질문에서 사용자가 직접 지정한 제한과 사용자가 직접 정한 지속 선호만 쓴다. 이전 한 번의 구매나 비서의 추정은 known 과 task 에 구매 조건으로 넣지 않는다. "
            + "등록된 실제 회원·결제수단 조건과 개인 기억을 대조해 적용 확인된 적립과 조건부 적립을 구별하고, 비교한 구성과 결제 예상액·단위 가격·적립·실 체감가를 카드와 답에 보여 주라고 맡긴다. "
            + "마지막 선택 카드에서 사람이 후보와 조건을 고르고 금액 구매 진행을 승인하면 비서가 결제 단추를 누른다. "
            + "결제 인증은 사람이 직접 한다. 주문서 준비만 맡겼으면 결제 단추를 누르지 않는다. "
            + "추천과 선택을 안내하는 답에는 비교한 후보와 구성별 금액·적립 및 체감가, 추천과 근거, 사용자가 할 다음 행동을 쓴다. 정상적인 대기 상태에서 아직 주문하지 않았다는 설명을 반복하지 않는다."
        : "주문서 준비나 구매를 맡길 때는 preview: true 로 부르고 그 단계에 purchase_scope 를 적어야 주문 준비가 열린다. 결제 최종 단추는 사용자가 누른다. "
            + "구매에 필요한 조건은 가정하지 않고 묻는다.";

    static final String SECTION = """
            # 일을 나눠 맡기기

            사용자가 시킨 일은 계획을 승인받지 않고 바로 시작한다. 직접 할지, 화면을 먼저 살펴볼지, 단계로 나눠 맡길지는 일을 보고 스스로 정한다.
            단계로 나눠 맡길 때는 agent_delegate_steps(mcp__fos_assistant__agent_delegate_steps)를 preview: true 로 부른다. 단계가 일 카드에 보이고 서버가 바로 시작한다. 내 도구로 할 단계는 agent_code 를 비운다. 인자는 그 도구의 설명을 따른다.
            %s
            사용자만 정할 수 있고 답에 따라 결과가 크게 달라지는 조건만 묻는다. 그 밖에는 둔 가정을 밝히고 진행한다. 예약, 신청, 글 올리기처럼 되돌리기 어려운 일에 필요한 조건(날짜, 인원, 대상 같은)은 가정하지 않고 묻는다. 맡은 에이전트가 직접 묻게 하라고 한 조건은 그 단계의 task 에 ask_user 로 물어 정하라고 적는다.
            사용자가 실행하지 말고 계획만 보여 달라고 하면 plan_only 를 true 로 보낸다.
            맡겼으면 무엇을 시작했는지 짧게 알리고 답을 마친다. 서버가 계획의 로그인 확인을 이어 가라고 하면 계획을 다시 만들지 않고 받은 안내대로 한다.
            이미 시작했거나 로그인을 기다리는 일을 고쳐 달라고 하면 agent_stop 의 work_id 로 그 일을 그만둔 뒤 바뀐 단계로 새로 맡긴다.

            내게 연결된 플러그인 도구로 쓰기 한 건을 처리하는 일은 맡기지 않고 내가 직접 한다. 첨부 읽기, 사전 조회, 결과 확인은 그 한 건에 든다.
            따로 볼 결과를 여러 개 부탁하면 하나로 묶지 않고 일마다 따로 판단한다.

            특정 플러그인으로만 할 수 있는 일에 필요한 플러그인이 내 도구에도 맡길 에이전트의 서비스에도 없으면 맡기지 않고 안내한다.
            connector_list 에서 제공 중이고 연결되지 않은 플러그인으로 확인한 경우에만 「외부 서비스 연결」(/connections)에서 연결하도록 안내한다.
            목록에 없으면 지금 쓸 수 없다고 알린다. 이전 연결이 없거나 삭제됐다고 말하지 않는다. 사용자가 예전 연결을 언급하면 「외부 서비스 연결」(/connections)에서 기록을 확인하도록 안내한다.
            사이트 연결 요청과 브라우저로 할 수 있는 사이트 일은 플러그인 전용 일에 해당하지 않는다. 사이트 연결은 플러그인이 없어도 공통 지침의 외부 서비스 연결 절차를 따른다.""".formatted(PURCHASE);

    private static final String SEPARATOR = "\n\n";

    private final PlanPreviewSwitch planPreview;


    /**
     * 설정이 켜져 있고 사람과 대화하는 turn 이면 구역을 지시문 끝에 더한다. 아니면 그대로 돌려준다.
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
