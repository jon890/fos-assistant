-- 평가 대화의 자리다. 앞 버전이 연 평가 대화는 비어 있고 새 버전이 한 번 지운다(docs/features/admin/admin-eval-service/design.md 의 「남긴 대화와 비우지 못한 것」).
ALTER TABLE conversation
    ADD COLUMN evaluation_session JSON NULL
        COMMENT '평가 전용 사용자의 대화가 갖는 자리의 JSON. 지울 때(deleteAfter)와 아직 비우지 않은 것(uncleaned: 주인, 시작한 때, 고정한 모델, 만든 것)을 담는다. NULL 은 평가 대화가 아니거나 이 칸이 생기기 전에 연 평가 대화다';
