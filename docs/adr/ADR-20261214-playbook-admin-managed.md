## ADR-20261214 / playbook-admin-managed: 공용 playbook은 관리자 기능으로만 만들고 고친다

- **status**: `accepted`
- Date: 2026-12-14
- **decision-type**: `engineering-process`
- 2026-12-16 개정: 옛 시드의 Java 마이그레이션과 `playbooks/` 입력은 [ADR-20261216 / migration-baseline](../../backend/docs/adr/ADR-20261216-migration-baseline.md) 의 기준 스냅샷으로 합쳐 지웠다. 새 설치의 초기값은 스냅샷의 공용 playbook 파일이 넣는다. 아래 "보존한다" 는 그 전까지의 규칙이다. 새 시드를 만들지 않는 결정은 그대로다.
- 2026-12-22 개정: 관리자가 반영한 DB 원문을 `playbook-history/`에 내보내 Git 이력을 남긴다. 두 곳의 내용이 어긋나면 DB 원문을 따르고 사본을 다시 내보낸다.
- 2026-12-24 개정: 사본 폴더의 이름을 `playbook-history/`에서 `playbook/`으로 바꾼다. 폴더에는 이력이 아니라 지금 원문이 들어 있고, 이력은 Git이 갖기 때문이다. DB가 원본이고 서버가 사본을 읽지 않는 것은 그대로다.
- **현재 규칙의 원본**: [작업 지식 등록 절차](../features/memory/task-knowledge/README.md#공용-playbook-추가와-수정), [관리자 편집 설계](../features/memory/task-knowledge/design.md#공용-playbook-관리), [관리자 API](../../contracts/control-plane/admin/task-knowledge.yaml)

### 결정

[ADR-20261204 / task-knowledge](ADR-20261204-task-knowledge.md)의 공용 DB 원본과 관리자 검토를 새 사이트 등록과 실측한 요령에도 적용한다. 브라우저 공통 요령도 같다. 새 시드 마이그레이션은 만들지 않는다. 이미 적용한 Java 마이그레이션과 `backend/core/src/main/resources/playbooks/`의 입력은 그대로 보존한다. 입력 바이트가 바뀌면 Flyway 체크섬 검사가 실패할 수 있고 새 설치에서도 과거 이력을 재현할 수 없다.

이 결정은 [구매와 예매 설계의 작업 지식 배포](../features/connectors/shopping-order-by-model/design.md#작업-지식-배포) 절과 사이트별 시드를 추가하던 결정 및 구현 순서를 대체한다. [저장소 검사](../../test/repo/migration-immutable.test.ts)에서 전환 뒤 새 원문 폴더 또는 Java나 SQL로 작성한 새 시드가 추가되면 실패한다.

사본은 원문 차이 비교와 PR 검토에 쓴다. 서버는 사본을 읽지 않는다. 빌드 산출물과 마이그레이션에도 넣지 않는다. 사본을 내보내고 확인하는 순서는 [작업 지식 등록 절차](../features/memory/task-knowledge/README.md#공용-playbook-추가와-수정)를 따른다.

### 맥락과 대안

2026-12-14에 playbook PR 다섯 건에서 마이그레이션 번호 충돌로 네 차례 다시 올렸다. 번호를 미리 예약해도 글을 고칠 때마다 CI와 배포를 기다려야 한다. DB에 직접 쓰면 관리자 권한 확인, 사이트 전체 검증, 동시 편집 확인과 이력을 따로 구현해야 한다. 기존 관리자 API가 이 절차를 한곳에서 처리한다.

### 결과

관리자가 저장하면 다음 실행부터 바뀐 내용을 읽는다. 새 설치에는 과거 초기값만 들어가므로 이후에 추가한 요령은 관리자 기능으로 별도 등록해야 한다. 새 사이트는 관리자 화면에서 제안을 받아들이거나 관리자가 API로 직접 등록한다. CI는 고정 본문으로 동작을 검증하고, 실제 요령은 반영 뒤 평가 전용 사용자로 품질 묶음을 돌려 확인한다.
