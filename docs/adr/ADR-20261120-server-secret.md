# ADR-20261120 / server-secret: 서버 비밀값은 KEK 로 감싸 데이터베이스에 두고 관리자 화면에서 바꾼다

**운영 서버의 파일에는 비밀값을 감싸는 key(KEK)를 두고, 서버가 쓰는 비밀값은 그 key 로 암호화해 `server_secret` 테이블에 둔다. 저장한 원문은 다시 보여 주지 않는다.**

## 왜

비밀값을 하나 넣거나 바꿀 때마다 운영 서버의 파일을 만들고 컨테이너를 다시 띄워야 했다.
웹 푸시 키를 더할 때도 코드를 머지하기 전에 서버 작업부터 해야 했다.

사용자 본문은 이미 KEK 를 쓰는 암호화로 지키고 있고, KEK 는 데이터베이스와 그 백업에 없다.
서버 비밀값도 같은 KEK 로 감싸면 데이터베이스 사본만으로는 읽을 수 없다.

## 정한 것

- **감싸기**: 값을 AES-256-GCM 으로 암호화한다. 값의 이름을 함께 묶어, 암호문을 다른 이름의 줄로 옮기면 풀리지 않는다.
- **KEK 가 없을 때**: 저장을 거절한다. 원문으로 저장하는 길은 없다.
- **예외 하나**: 브라우저 서비스의 서명 비밀은 KEK 가 없으면 Control Plane 의 메모리에만 둔다. KEK 없는 설치에서도 「내 브라우저」 가 돌게 하려는 것이다(사용자 결정, 2026-12-09).
- **보이기**: 관리자는 값을 넣거나 바꾸거나 지울 수 있지만 원문을 다시 보지 못한다. 서버만 쓰는 서명 비밀은 서버가 만든다.
- **반영**: Control Plane 이 쓰는 값은 다시 띄우지 않고 다음에 쓸 때부터 바뀐다.
- **KEK 교체**: 새 KEK 로 이 테이블의 값도 다시 감싼다.
- **옮기지 않는 값**: KEK, 데이터베이스 비밀번호, 웹과 Control Plane 이 나눠 갖는 비밀값, Hermes 대시보드 토큰, 구독 로그인 파일은 옮기지 않는다.
- **아직 옮기지 않은 값**: profile API key 와 provider API key 도 옮기기로 했지만 아직 운영 파일과 Hermes 쪽에 있다. 순서는 [스펙](../features/platform/secret-store/spec.md)이 갖는다.

## 고르지 않은 방법

- **파일과 환경 변수에 그대로 둔다**: 값을 바꿀 때마다 서버 작업과 재기동이 든다.
- **모든 비밀값을 옮긴다**: 웹은 데이터베이스를 읽지 않고, 대시보드 토큰은 Hermes 와 값을 맞추는 통로 자체라 기동 순서가 꼬인다.
- **서버용 데이터 key 를 한 층 더 둔다**: 사용자 본문과 달리 줄만 지우면 값이 사라지고, 값이 적어 다시 감싸는 비용도 작다.
- **원문을 다시 보이는 단추를 둔다**: 화면과 브라우저 기록으로 원문이 나갈 길이 생긴다.
- **클라우드 KMS 를 쓴다**: 외부 의존과 비용이 는다. key 를 다루는 코드를 따로 두어 나중에 바꿀 수 있다.

## 감수하는 점

- **KEK 를 잃으면**: 저장한 서버 비밀값을 모두 다시 넣거나 만들어야 한다. 웹 푸시는 모든 기기를 다시 등록해야 한다.
- **KEK 와 데이터베이스를 함께 가진 사람**: 비밀값을 읽을 수 있다. 사용자 본문과 같은 한계다.
- **provider API key 의 사본**: 옮긴 뒤에도 Hermes 가 자기 파일에 원문을 저장하므로 그쪽 사본이 남는다.

---

- **status**: `accepted`
- Date: 2026-11-20 (2026-12-09, 2026-12-24 에 고침)
- 정한 사람: 사용자
- 값마다 지금 두는 곳: [비밀값을 두는 곳](../code-architecture.md#비밀값을-두는-곳)
- 스펙과 설계: [`spec.md`](../features/platform/secret-store/spec.md), [`design.md`](../features/platform/secret-store/design.md)
- 코드: [`DatabaseServerSecrets`](../../backend/shared/src/main/java/com/bifos/assistant/crypto/infra/DatabaseServerSecrets.java), [`BrowserServiceSecret`](../../backend/core/src/main/java/com/bifos/assistant/browser/service/application/BrowserServiceSecret.java)
- 이어진 결정: KEK 는 [ADR-20261008 / data-encryption](../../backend/docs/adr/ADR-20261008-data-encryption.md)
