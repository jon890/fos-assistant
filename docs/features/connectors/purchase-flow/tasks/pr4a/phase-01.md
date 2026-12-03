# 판매처 선택부터 주문서 결제 넘기기
## 목표
판매처 선택을 한 번만 승인하고 주문서를 확인한 뒤 결제를 사람에게 넘긴다.

## 컨텍스트
**근거 문서**: `docs/features/connectors/purchase-flow/spec.md`, `docs/features/connectors/purchase-flow/design.md`

**범위 외**: 결제수단 카드와 맡긴 일 진행 표시.

REQ4, REQ5, REQ8, REQ9. 판매처 선택은 서버에서 계산하고 기존 승인 실행과 주문서 확인을 재사용한다.
## 변경 파일
| 경로 | 변경 |
| --- | --- |
| `backend/src/main/java/**` | 신규/수정 (선택과 메시지 저장, 승인 시작, 도구 정책과 맡김) |
| `backend/src/main/java/com/bifos/assistant/connector/approval/application/dto/OfferCheckout.java` | 삭제 |
| `backend/src/test/**` | 신규/수정 (승인, 금액과 실행 검증) |
| `backend/docs/data-schema.md` | 수정 (선택 시각과 실행 정리) |
| `backend/src/main/resources/quality/bundles/purchase-flow.json` | 수정 (대화 평가) |
| `web/**` | 신규/수정 (카드 문구, 같은 출처 검증, 브라우저 검사) |
| `connectors/naver-shopping/**` | 신규/수정 (스킬과 선언, 버전) |
| `hermes/**` | 신규/수정 (도구 정책 계약) |
| `docs/features/**` | 신규/수정 (현재 동작과 설계 정정) |
## 작업 항목
### 1. 답변과 판매처 선택이 경합하면 기존 대화 잠금으로 거절한다. 선택과 사용자 메시지를 저장하고 잠금을 넘겨 새 turn을 실행한다.
### 2. 승인 재개에서 카드로만 새 구매를 시작한다. 기존 실행 경로와 금액 검사를 다시 쓴다.
### 3. 메인 비서가 결과를 기다리지 않고 맡기게 하고 모델이 준비 도구를 직접 부르지 못하게 한다.
### 4. 카드 안내와 같은 출처 검사를 고치고 검증 후 인계한다.
## 검증
```bash
./backend/gradlew -p backend test --tests "*ProductOffersTest" --tests "*CheckoutApprovalTest" --tests "*McpDelegateWaitTest"
python3 -m unittest discover -s hermes/tests -p test_connector_manifest.py
pnpm --dir web test:browser product-offer-card.spec.ts
node scripts/dev/check-local.ts --fast
```
## 인수 검증 계획
| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ4, REQ9 | 상품 고르기 카드 | 진행 중 선택, 정상 선택, 중복 선택, 가격 인상 | 진행 중에는 OPEN 유지, 계산한 메시지 한 번, 가격이 오르면 실행 없이 실패 | 가짜 Hermes | 코디네이터 | push 후 | PR 전 |
| REQ5 | 맡길 실행을 가짜 Hermes 에서 멈춤 | 기다리지 않고 맡김 | 실행 번호 즉시 반환 | 가짜 Hermes | 코디네이터 | push 후 | PR 전 |
| REQ8 | 구매 링크 | 직접 준비와 판매처 승인 시도 | 판매처 단추로만 시작, 직접 호출 거절 | 플러그인과 브라우저 | 코디네이터 | push 후 | PR 전 |
