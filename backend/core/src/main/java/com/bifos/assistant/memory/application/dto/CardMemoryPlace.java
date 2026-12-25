package com.bifos.assistant.memory.application.dto;

/**
 * 질문 카드의 저장 선택지가 남길 자리다. 제목이 같은 기억이 있으면 그 기억이고, 없으면 영역 하나다.
 *
 * @param refusal 카드로 저장할 수 없는 까닭. 저장할 수 있으면 null 이다
 * @param area 카드에 보일 영역 이름. 저장할 수 없으면 빈 글이다
 * @param memoryId 바꿀 기존 기억의 번호. 새로 남길 것이면 null 이다
 * @param revision 그 기억의 지금 판. 새로 남길 것이면 null 이다
 */
public record CardMemoryPlace(Refusal refusal, String area, Long memoryId, Integer revision) {

    /** 카드로 저장할 수 없는 까닭이다. */
    public enum Refusal {
        /** 그 에이전트가 기억을 남길 수 있는 영역이 아니다. */
        COLLECTION_NOT_ALLOWED,
        /** 제목이 같은 기억이 둘 이상이라 어느 것을 바꿀지 정할 수 없다. */
        SAME_TITLES,
        /** 프로필 칸과 겹쳐 일부를 가린 기억이라 카드에 보인 글과 저장되는 글이 달라진다. */
        HELD
    }


    public static CardMemoryPlace refused(Refusal refusal) {
        return new CardMemoryPlace(refusal, "", null, null);
    }
}
