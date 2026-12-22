## ADR-030: 모델과 effort 는 대화가 고르고 기본값은 Hermes profile 이 갖는다

- **status**: `superseded`

**전체 대체** (2026-12-04). 현행 결정은 아래에서 확인한다.

- [ADR-20261101 / model-setting](../../../../docs/adr/ADR-20261101-model-setting.md)
- [ADR-060](../../../../docs/adr/ADR-060-reasoning-effort-의-지원은-확인한-것만-보이고-모르면-미확인으로-둔다.md)
- [ADR-018](../ADR-018-사용자-추가는-control-plane-이-끝까지-한다.md)

이하 본문은 당시 결정과 그 근거를 보존한 기록이다.

- 대화가 provider 와 모델, effort 를 직접 고르는 부분은 [ADR-20261101 / model-setting](../../../../docs/adr/ADR-20261101-model-setting.md) 이 대체했다. 대화는 그룹이 정한 슬라이더 칸만 고른다. 기본값을 profile 에 두는 부분은 ADR-054 가 대체했다.
- **결정**: 에이전트는 모델을 갖지 않는다. 사용자가 대화마다 모델과 reasoning effort 를 고르고, 고른 값은 그 대화에 남는다.
  고르지 않은 대화는 `/v1/runs` 에 `provider`, `model`, `model_options` 를 보내지 않아 그 profile 의 기본값으로 돈다.
  고를 수 있는 모델은 그 대화 에이전트의 profile 에 Hermes 가 답하는 목록이며, Control Plane 은 그것을 저장하지 않는다.
- **맥락**:
  - [ADR-007](ADR-007-에이전트가-모델과-도구를-함께-정한다.md) 은 에이전트를 고르면 모델이 정해지게 했다.
    그 뒤 에이전트마다 순서 있는 모델 목록(`agent_model_option`)을 두고, provider 가 막히면 다음 순위로 넘기는 코드를 Control Plane 이 가졌다.
  - 같은 에이전트로도 가벼운 일과 무거운 일을 번갈아 한다. 블로그 초안처럼 절차가 정해진 일은 싼 모델로 충분한지 반복해 써 보며 견주려 한다(2026-09-29 사용자).
    에이전트를 바꾸지 않고 모델과 effort 만 바꾸는 길이 필요했다.
  - 모델 목록과 기본 모델을 우리 표에 복사해 두면 Hermes 와 어긋난다. 실제로 Hermes 목록이 오래돼 `gpt-6-luna` 가 빠진 일이 있었고, 원인은 Hermes 판과 폐기된 로그인 토큰이었다. Hermes 를 고친 뒤에는 목록이 맞았다.
  - 한 provider 안에서 계정을 돌려 쓰고 막힌 계정을 쉬게 하는 것은 Hermes 의 `hermes auth` 가 이미 한다([`hermes/docs/contract/runs-api.md`](../../../../hermes/docs/contract/runs-api.md#소진은-본문으로만-알-수-있다)).
  - 원칙: Hermes 가 관리할 것은 Hermes 에 두고 정말 필요한 것만 동기화한다.
- **당시 개정**: ADR-007 의 대안 기각 "요청마다 모델을 지정한다" 를 뒤집는다. 그때 버린 까닭(같은 대화에서 모델이 섞여 비용 기록을 읽기 어렵다)은 실행마다 실제로 돈 모델과 요청한 effort 를 기록해 푼다.
  [ADR-018](../ADR-018-사용자-추가는-control-plane-이-끝까지-한다.md) 의 "첫 로그인에 에이전트가 안 생길 수 있다" 도 대체한다. 첫 로그인은 모델을 읽지 않고 에이전트를 만든다.
- **당시 개정**: "기본값은 Hermes profile 이 갖는다" 와 대안 기각 "전역 기본 모델과 effort 를 우리 DB 에 둔다" 는 [ADR-054](ADR-054-에이전트-기본-모델과-모델-숨김은-control-plane-db-가-갖는다.md) 가 대체했다. 에이전트 기본 모델은 Control Plane DB 가 정하고 DB 값이 이긴다.
  모델과 effort 는 대화가 고른다, 목록은 저장하지 않고 Hermes 에 묻는다는 부분은 그대로다.
- **대안 기각**:
  - **에이전트의 모델 목록을 그대로 두고 주인만 고치게 한다.** 모델을 바꾸려면 에이전트 설정을 바꿔야 하고, 같은 에이전트의 다른 대화도 함께 바뀐다.
  - **전역 기본 모델과 effort 를 우리 DB 에 둔다.** Hermes profile 의 기본값과 둘이 되어 어느 쪽이 맞는지 판단해야 한다.
  - **모델 목록을 주기적으로 우리 표에 동기화한다.** 목록이 필요한 때는 사용자가 고르는 순간뿐이다. 그때 물어 짧게 들고 있으면 된다.
  - **관리자가 모델 이름을 직접 적어 목록에 더한다.** 목록이 빠진 원인은 Hermes 쪽에 있었고, 그것을 고치자 필요가 없어졌다.
  - **provider 가 막히면 Control Plane 이 다른 모델로 넘긴다.** 넘길 순서를 우리가 가져야 한다. 대신 모델은 Hermes profile 의 `fallback_providers` 몫이다. 지금은 비워 두어 한 사람의 요청이 다른 모델로 넘어가지 않는다([`hermes/docs/contract/upgrade.md`](../../../../hermes/docs/contract/upgrade.md)).
- **결과**:
  - 얻는 것:
    - 대화 안에서 모델과 effort 를 바꿔 이어 간다. 모델을 바꿔도 같은 session 을 쓰므로 맥락이 남는다([`hermes/docs/contract/runs-api.md`](../../../../hermes/docs/contract/runs-api.md#모델을-바꿔-이어도-맥락이-남는다))
    - 실행마다 모델과 effort 가 남아, 쓰면서 모은 기록으로 모델을 견준다
    - 모델 목록, 기본 모델, 막힌 계정을 우리가 따로 들고 있지 않는다
  - 감당할 것:
    - Hermes 가 멈추면 모델 목록을 보이지 못한다. 기본값으로 대화는 된다
    - provider 가 막히면 그 실행은 실패로 남고, 사용자가 다른 모델을 골라 다시 보낸다
    - effort 는 모델마다 받는 값이 달라, 받지 않는 값은 Hermes 가 가장 가까운 값으로 맞춘다. 화면의 선택과 실제가 다를 수 있다
    - 그 전의 실행 기록에는 effort 가 없다
    - 흐름의 하위 실행도 부모 대화가 고른 모델을 쓴다. 하위 에이전트의 profile 에 그 provider 의 로그인이 없으면 그 실행은 실패한다. 지금은 모든 profile 이 같은 전역 로그인 저장소를 써서 생기지 않는다
