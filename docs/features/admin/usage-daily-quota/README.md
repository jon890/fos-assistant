# 공용 사용량의 사용자별 하루 한도

상태: 일부 구현

covers: `docs/features/admin/usage-daily-quota/spec.md`, `docs/features/admin/usage-daily-quota/design.md`

그룹이 함께 쓰는 AI 계정의 사용량을 사용자마다 하루 금액으로 제한하고, 한도를 넘으면 자기 계정으로 이어 가거나 멈추는 기능이다.
한도를 잴 금액을 모델 호출마다 정산하고, 가격을 몰라 금액을 셀 수 없는 모델을 서버 안에서 골라내는 것까지 구현했다.
그 모델을 관리자에게 알리는 API 와 화면, 한도 구분과 오늘 금액, 한도 적용은 아직 구현하지 않았다.
요구와 결정, 지금 흐름과 바꿀 흐름의 그림은 [스펙](spec.md) 이, 바꿀 모듈과 데이터, PR 순서는 [기술 설계](design.md) 가 갖는다.
