# 실제 쇼핑몰과 영화관의 주문과 결제를 흉내 내는 모의 가게

상태: 일부 구현

실제 돈을 쓰지 않고 비서의 구매를 상품 고르기부터 결제 뒤 내역 확인까지 테스트하는 가게다. 네이버 스마트스토어, 올리브영, 무신사, 쿠팡에서 주문하고 영화를 예매할 때의 화면 순서와 금액 계산을 지어낸 상품으로 따른다.

covers: `infra/local/mock-store/`

- 무엇을 흉내 내고 비서에게 무엇을 바라는지는 [스펙](spec.md)이 갖는다.
- 가게의 구조, 자료의 모양, 화면마다의 근거, PR 순서는 [설계](design.md)가 갖는다.
- 테스트 한 번이 도는 순서는 [흐름](flow.md)이 그림으로 갖는다.

지금은 네이버를 닮은 가게가 있다. 전용 브라우저 창에서 검색부터 옵션 창, 바로 구매, 주문서, 약관, 새 창의 결제와 비밀번호 키패드, 두 내역까지 사람이 직접 누를 수 있다. 모델 없이 모든 상황을 실제 Chromium 에서 끝까지 눌러 보고, 지나는 화면을 제품의 화면 읽기가 바르게 읽는지 보는 확인도 있다. 로컬 슬롯의 실제 비서가 이 가게에서 상황 하나를 여러 번 사게 하고 가게의 장부로 판정하는 명령(`run.ts`)도 있다. 포인트를 고르거나 로그인하는 사람 몫, 비슷한 앞 주문을 묻는 질문의 답, 다른 가게는 아직 없다.

```bash
# cwd: 저장소 root
node infra/local/mock-store/check-data.ts             # 자료의 연결과 합계를 검사한다
node infra/local/mock-store/check-data.ts --screens   # 상황마다 화면을 눌러 끝까지 사고, 제품의 화면 읽기로도 읽는다
node infra/local/mock-store/open.ts price-up          # 상황 하나로 가게를 연다
node infra/local/mock-store/run.ts password --slot shop  # 로컬 슬롯의 실제 비서가 이 가게에서 3번 사게 하고 판정한다
```

가게를 열고 장부를 읽는 법은 [로컬 실행 문서](../../../../infra/local/README.md#모의-가게-열어-보기)에, 비서와 돌리는 법은 [그 다음 절](../../../../infra/local/README.md#모의-가게에서-실제-비서-돌리기)에 있다.

지금 저장소에 있는 모의 가게와 다른 점은 [설계의 차이 표](design.md#지금-가게와-실제-화면의-차이)에 있다. 구매 동작의 규칙은 [대화로 하는 쇼핑 구매](../../connectors/purchase-flow/README.md)와 [돈 화면 판단](../../connectors/money-screen-judgment/README.md)이 갖고, 이 기능은 그 규칙을 바꾸지 않는다.
