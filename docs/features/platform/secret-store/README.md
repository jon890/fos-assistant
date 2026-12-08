# 서버 비밀값

상태: 일부 구현

관리자가 서버 비밀값을 관리자 화면에서 넣고 바꾸며, Control Plane 이 그 값을 KEK 로 암호화해 데이터베이스에 두는 기능이다.

covers: `backend/core/src/main/java/com/bifos/assistant/crypto/domain/ServerSecrets.java`, `backend/core/src/main/java/com/bifos/assistant/crypto/infra/DatabaseServerSecrets.java`, `backend/core/src/main/java/com/bifos/assistant/browser/application/GatewaySecretService.java`, `backend/admin/src/main/java/com/bifos/assistant/admin/secret/`, `web/packages/admin/src/components/admin/admin-secret-list.tsx`, `web/src/app/admin/secrets/`

들어온 비밀값마다 만들기와 지우기가 무엇을 바꾸는지는 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 요구와 결정은 스펙 [`secret-store/spec.md`](spec.md), 구조는 설계 [`secret-store/design.md`](design.md), 장기 결정은 [ADR-20261120 / server-secret](../../../adr/ADR-20261120-server-secret.md) 이 갖는다.
지금 비밀값을 두는 곳은 [`code-architecture.md`](../../../code-architecture.md) 의 「비밀값을 두는 곳」 이 갖는다.

처음 볼 곳은 이렇다.

- 저장과 KEK 암호화: `ServerSecrets`, `DatabaseServerSecrets`
- 브라우저 중계 서명 비밀: `GatewaySecretService`
- 관리자 API 와 화면: `backend/admin/src/main/java/com/bifos/assistant/admin/secret/`, `web/packages/admin/src/components/admin/admin-secret-list.tsx`

## 남은 것

스펙의 PR 나눔대로 profile API key(PR2), provider API key 와 Hermes 동기화(PR3)가 남았다.
