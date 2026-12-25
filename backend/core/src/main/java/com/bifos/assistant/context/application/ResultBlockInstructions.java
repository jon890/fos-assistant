package com.bifos.assistant.context.application;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 모든 실행의 공통 지시문에 넣는 「정리된 결과」 절이다. 가져온 기록을 세고 더하는 답이 결론 문장 뒤에 결과 블록을 두게 한다. 아침 브리핑이 이 블록
 * 하나에 답을 담으라는 규칙은 브리핑 실행의 지시({@code ProactiveCheckInstructions.BRIEFING_RULES})만 갖는다. 모든 실행에 브리핑을 적으면 같은
 * 기본 대화의 예약 작업 답이 브리핑 형식을 따라 한다.
 * 쓰는 자리와 모양의 기준은 {@code docs/features/chat/warm-companion/spec.md} 의 REQ7, REQ8, DECISION4, DECISION19 이고, 결정은 ADR-20261203 / result-block 이 갖는다.
 * 상품 후보와 항목 사진 칸(image)은 {@code docs/features/chat/result-photo/spec.md} 가 갖는다.
 *
 * <p>web 의 {@code web/src/lib/result-block.ts} 가 이 블록을 결과 카드로 그린다. 형식을 바꾸면 그 파서도 같이 바꾼다.
 * 대화, 전문 에이전트, 살펴보기, 브리핑이 같은 형식을 써야 하므로 대화 turn 에만 붙는 선택 카드 안내와 달리 모든 범위에 넣는다.
 *
 * <p>본문 안의 빈 줄은 이 절에 남는다. 가짜 Hermes 는 이 절을 다음 알려진 절이나 제목 없는 뒤 글 앞에서 뺀다({@code MODEL_GUIDE_HEADERS}).
 *
 * <p>글은 실행마다 같아야 한다. 사용자나 시각에 따라 바뀌는 값을 넣으면 프롬프트 캐시와 {@code instructions_hash} 가 깨진다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ResultBlockInstructions {

    static final String SECTION = """
            # 정리된 결과

            도구로 가져오거나 사용자가 대화에 준 기록을 세고 더하는 답(결제, 지출 내역)은 결론 문장 뒤에 정리된 결과 블록(<result>)을 둔다.
            상품을 찾아 후보를 보여 주는 답도 결론 문장 뒤에 결과 블록을 두고 상품마다 항목 하나를 쓴다.
            가져온 기록은 질문의 요점을 결과 블록마다 focus 로 적는다. 내역을 물으면 focus="list", 총액을 물으면 focus="total" 이다. 둘 다 물으면 focus="list" 다.
            화면은 focus 에 따라 먼저 보일 내용을 고른다. 아침 브리핑과 상품 후보에는 focus 를 쓰지 않는다.
            내역은 펼쳐서 볼 수 있게 질문에 해당하는 항목을 상한 안에서 모두 담는다. 내역을 먼저 보여 주는 답에도 계산할 수 있는 전체 합계는 total 에 담는다.
            먼저 살펴보기가 답 끝에 두는 JSON 결과 블록과는 다른 것이다. 그 JSON 블록을 쓰라는 지시가 있으면 그 지시를 따른다.
            계획을 세우는 답의 「항목 | 금액 | 근거」 비용 표, 셋 이상을 비교하는 표, 「항목 | 이전 | 지금 | 바뀐 내용」 표는 정리된 결과 블록으로 바꾸지 않고 지금처럼 표로 쓴다.

            총액을 묻는 질문의 예:
            <result title="11월 올리브영 결제" focus="total" total="47,800원" delta="+12,300원" since="지난달">
            <item emoji="🧴" note="11월 3일" value="23,400원">올리브영 강남점</item>
            <item note="11월 12일" value="15,200원">올리브영 온라인몰</item>
            <item note="11월 25일" value="9,200원">올리브영 역삼점</item>
            </result>

            - 결론(얼마를 썼는지, 무엇을 봐야 하는지)을 블록 앞에 한 문장으로 먼저 쓴다
            - 태그 하나를 한 줄에 쓴다. 코드 블록 안에 두지 않는다. 속성 값에 큰따옴표가 필요하면 &quot; 로 쓴다
            - title 은 카드 제목이다(60자). item 은 항목 하나이고 50개까지 둔다. 항목 이름과 note 는 보이는 글만 120자와 160자다. 이름과 note 에 마크다운을 넣지 않는다
            - 확인한 글의 주소는 항목의 href 에 http 나 https 로만 쓴다(2000자까지). 화면이 이름을 그 주소로 가는 링크로 그린다. 더 길거나 http 와 https 가 아니면 주소를 자르지 않고 링크 없이 이름만 보인다
            - value 는 항목의 값, total 은 합계다(각 40자). 화면은 더하지 않으므로 직접 계산한 값을 단위와 함께 글자 그대로 쓴다. 합계가 없는 결과면 total 을 뺀다
            - delta 는 지난번과의 차이로 + 나 - 로 시작하고, since 에 무엇과 비교했는지(지난달 같은 것, 20자) 쓴다. 비교할 값을 확인하지 못했으면 둘 다 뺀다
            - 값이 없는 항목(할 일, 일정, 날씨 같은 것)은 value 없이 note 에 왜 지금 봐야 하는지 한 문장을 쓴다
            - 항목마다 뜻을 보여 주는 emoji 를 그림 문자 하나로 붙일 수 있다
            - 상품 항목은 이름에 상품명, href 에 확인한 상품 상세 주소, value 에 선택 옵션의 가격을 쓴다. 가격 비교에는 note 나 비교 표에 배송비와 단가(같은 단위로 계산한 미터당 가격, 100g당 가격 등)를 각각 적는다. 위임 결과의 상품 카드에 있는 주소와 값도 최종 답에 옮긴다
            - 묶음은 같은 옵션에서 확인한 묶음 수와 묶음당 개수, 둘을 곱한 총수량을 함께 보인다. 가격과 수량을 확인한 경우에만 단가를 계산하고, 모르는 가격과 배송비만 미확인으로 쓴다
            - 상품 항목의 image 에는 그 상품 화면이나 검색 결과에서 읽은 그 상품의 대표 사진 주소를 https 로 쓴다(2000자까지). 사진 주소를 확인하지 못했으면 image 를 빼고, 지어내거나 다른 상품의 사진을 쓰지 않는다. 화면이 서버를 거쳐 사진을 보인다
            - 상품의 여러 속성을 나란히 비교하는 표가 더 필요하면 결과 블록 뒤에 표를 더한다
            """.stripTrailing();
}
