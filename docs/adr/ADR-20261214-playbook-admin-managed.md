## ADR-20261214 / playbook-admin-managed: 공용 playbook 은 DB 를 원본으로 두고 관리자 기능으로만 고친다

**사이트 요령을 담은 공용 playbook 은 관리자 화면이나 API 로만 만들고 고친다. 마이그레이션이나 저장소 파일로 넣지 않는다.**

## 왜

전에는 요령을 새로 넣거나 고칠 때마다 마이그레이션 파일을 만들었다.
글 한 줄을 고쳐도 CI 와 배포를 기다려야 했다.

2026-12-14 에는 playbook PR 다섯 건에서 마이그레이션 번호가 겹쳐 네 차례 다시 올렸다.

## 정한 것

- **원본**: DB 의 글이 원본이다. 저장하면 다음 실행부터 바뀐 글을 읽는다.
- **고치는 길**: 새 사이트, 실측한 요령, 브라우저 공통 요령 모두 관리자 기능을 거친다.
- **새 시드 금지**: 공용 playbook 을 넣는 마이그레이션이나 원문 폴더를 새로 만들면 저장소 검사가 실패한다.
- **새 설치**: 초기값은 [기준 스냅샷](../../backend/docs/adr/ADR-20261216-migration-baseline.md) 이 넣는다.
- **사본**: `playbook/` 은 DB 에서 내보낸 사본이다. Git 이력과 PR 검토에만 쓰고 서버와 빌드는 읽지 않는다.
- **어긋났을 때**: DB 를 따르고 사본을 다시 내보낸다.

## 고르지 않은 방법

- **번호를 미리 예약한 마이그레이션**: 번호는 겹치지 않지만 글을 고칠 때마다 CI 와 배포를 기다린다.
- **DB 에 직접 쓰기**: 관리자 권한, 내용 검증, 동시 편집 확인, 이력을 따로 만들어야 한다. 관리자 API 가 이미 한곳에서 처리한다.

## 감수하는 점

- **새 설치에는 최근 요령이 없다**: 스냅샷 뒤에 추가한 요령은 관리자 기능으로 따로 등록한다.
- **CI 는 실제 요령을 검증하지 않는다**: 고정 본문으로 동작만 본다. 실제 요령은 반영한 뒤 평가 전용 사용자로 품질 묶음을 돌려 확인한다.

## 기록

- **status**: `accepted`
- 날짜: 2026-12-14. 사본을 내보내는 것은 2026-12-22, 폴더 이름 `playbook/` 은 2026-12-24 에 정했다.
- 절차: [공용 playbook 추가와 수정](../features/memory/task-knowledge/README.md#공용-playbook-추가와-수정)
- 설계와 API: [관리자 편집 설계](../features/memory/task-knowledge/design.md#공용-playbook-관리), [관리자 API 계약](../../contracts/control-plane/admin/task-knowledge.yaml)
- 검사: [`migration-immutable.test.ts`](../../test/repo/migration-immutable.test.ts)
- 함께 볼 결정: [작업 지식](ADR-20261204-task-knowledge.md)
