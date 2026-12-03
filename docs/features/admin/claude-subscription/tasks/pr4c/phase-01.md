# Claude 구독 로그인 격리와 한도 차단, 사진 전달 확인

## 목표

고정 Hermes와 Claude provider 플러그인으로 로그인 격리와 요청 차단을 확인한다.

**범위 외**: 실패 분류와 알림, 보조 호출 실패의 대체 경로 검사는 PR5 에서 맡는다.

## 컨텍스트

REQ6과 REQ19를 맡는다. 첫 단계에서 Hermes 보조 호출이 Claude 클라이언트를 만드는지 확인한다. 실패하면 구현을 멈추고 결정 요청을 보낸다. 설치 상태와 사진 판정은 dashboard-profile-api의 실제 로직을 쓴다.

**요구사항**: REQ6, REQ19

**근거 문서**: `docs/features/admin/claude-subscription/spec.md`, `docs/features/admin/claude-subscription/design.md`

## 의도 메모

테스트에서만 가짜 Claude CLI와 로컬 외부 API 대역을 둔다. Hermes core는 고치지 않는다.

## 작업 항목

### 1. profile 틀

기본 provider와 비어 있는 넘김 설정을 profile 틀에서 검사한다.

### 2. gateway 실측

고정 upstream을 설치해 실제 gateway와 가짜 CLI 사이의 요청을 기록한다.

### 3. CI

Hermes 코드, provider 선언, profile 틀이 바뀌면 CI에서 실측한다. 매일 실행에도 포함한다.

## 검증

```bash
python3 -m unittest discover -s hermes/tests -p test_claude_subscription_template.py
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `hermes/tests/test_claude_subscription_template.py` | 신규 |
| `hermes/tests/claude_subscription_live/run.py` | 신규 |
| `hermes/tests/claude_subscription_live/fake_claude.py` | 신규 |
| `.github/workflows/ci.yml` | 수정 |
| `docs/features/admin/claude-subscription/README.md` | 수정 |
| `docs/features/admin/claude-subscription/spec.md` | 수정 (목록과 실행의 인수 조건을 각각 명시) |
| `docs/features/admin/claude-subscription/design.md` | 수정 (목록 판정 실측 결과 반영) |
| `hermes/docs/hermes-contract.md` | 수정 (외부 프로세스 provider 목록 계약 정정) |

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ6 | 로그인한 gateway profile, 플러그인이 남은 profile, 플러그인을 지운 profile | 앞 profile에서 Claude를 요청하고 뒤 profile의 모델 목록을 읽는다 | CLI 대화 요청 전에 실패하고 뒤 profile의 목록에는 Claude가 없다 | 격리한 실제 Hermes gateway | worker | 없음 | PR 전 |
| REQ19 | usage와 limit event를 설정한 CLI | 94%, 이후 96%, 사용량 없음의 실행을 비교한다 | 첫 요청만 CLI 대화를 보내고 나머지는 실패한다 | 격리한 실제 Hermes gateway | worker | 없음 | PR 전 |
| REQ19 | 사진 설정이 다른 profile | 세 차단 조건과 정상 사진을 확인한다 | 차단은 대화까지 가지 않고 정상은 원본이 CLI에 도착하며 대체 endpoint에는 요청이 없다 | 격리한 실제 Hermes gateway | worker | 없음 | PR 전 |
