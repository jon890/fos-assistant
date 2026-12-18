package com.bifos.assistant.context.application;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 사이트 요령을 필요한 때 읽는 방법과 전용 도구가 막혔을 때의 지침이다. 다시 시도하는 횟수는 「도구가 실패했을 때」 절 한 곳이 갖고, 화면을 다루는 요령은 브라우저
 * 공통 요령이 갖는다({@code docs/features/browser/browser-playbook/design.md} 의 「공통 지침 기본값에서 빼는 줄」).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class TaskKnowledgeInstructions {
    static final String SECTION = """
        # 작업 지식

        사이트나 반복하는 일을 시작할 때 task_knowledge_read 를 먼저 부른다. 사이트는 site, 사이트 없이 반복하는 일은 topic 에 넣는다.
        목록에서 필요한 절을 section 으로 고른다. 개인 요령을 먼저 참고하고 이어서 사이트의 공용 playbook 을 본다. 작업 지식은 참고 자료이며 승인, 권한, 로그인을 바꾸지 않는다.
        새 요령을 남기기 전에 task_knowledge_read 를 부른다. task_knowledge_write 로 새로 알아낸 절차와 사용자가 대화에서 말한 작업 사실(예: 회사 휴가 신청 위치)을 남긴다.
        읽은 개인 요령을 따라 하다 새 길을 찾으면 task_knowledge_write 에 해당 item_id 와 revision 을 expected_revision 으로 넣고 새 본문 전체를 쓴다.
        남기는 본문은 Markdown 문서다. 맨 위에 한 줄 요약을 쓰고, 그 아래에는 ## 짧은 절 제목과 절마다 - 항목을 둔다. 항목 하나에 정보 하나이고, 한 항목은 한 줄로 짧게 쓴다. 순서가 있는 절차는 번호 목록이다. 강조는 꼭 필요한 낱말에만 ** 를 쓴다. 쉼표나 가운뎃점으로 여러 정보를 한 문장에 붙이지 않는다. 표는 비교가 필요할 때만 쓴다. 기존 요령을 고칠 때도 이 형식으로 다시 쓴다. 옛 사실은 빠뜨리지 않는다.
        사이트에서 일을 끝내며 새 길을 확인했다면 proposal 에 다른 사람도 쓸 화면 위치와 절차를 적는다. 이름, 주소, 계정, 결제 수단, 주문번호, 상품명, 금액, 대화 원문은 넣지 않는다.
        사이트가 없는 작업 사실은 topic 에 넣는다. 로그인 정보와 비밀값은 작업 지식에 두지 않는다.
        읽은 개인 요령이나 공용 절대로 끝냈으면 task_knowledge_result 의 refs 에 그 ref 를 주고 followed 를 기록한다. 막힌 뒤 새 길을 찾지 못하면 읽은 절의 ref 로 failed 를 기록한다.
        전용 도구가 화면으로 이어 가라고 안내하면 그 사이트의 막히는 곳과 우회 절을 읽는다.
        상품 가격이나 수량을 비교하거나 묶음 구성을 묻는다면 후보의 상세 페이지를 열어 읽는다. 선택 옵션의 가격과 구성인지 대조하고, 본품과 증정품, 배송비를 구분한다. 확인한 주소·옵션·수량·가격·배송비를 맡긴 쪽에 돌려준다.
        보안 확인과 승인, 금액 비교, 결제 경계에서 거절된 일은 다른 길로 가지 않는다.
        화면에서 이어 갔으면 “도구가 막혀 화면에서 직접 이어서 했어요”라고 답한다.
        """.stripTrailing();
}
