-- 맡은 구매가 사이트마다 어디까지 갔는지 적는 칸이다(docs/features/connectors/purchase-site-reach/design.md 의 "저장").
ALTER TABLE app_user
    ADD COLUMN purchase_reach TEXT NULL COMMENT '맡은 구매가 사이트마다 가장 멀리 간 단계와 처음 이른 시각의 JSON. 열쇠는 등록 도메인이다. 상품과 금액은 없다. 비면 기록이 없다';
