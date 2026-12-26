## ADR-20261204 / memory-job-runs: 하루 기억 정리는 collection 마다 그 collection 만 기억 도구로 다루는 버리는 session 에서 돈다

- **status**: `accepted`
- **개정(2026-12-20, 2026-12-26, 사용자 결정)**: 하루 정리 실행도 필요한 도구를 쓴다. 신원 영역만 따로 정리하며 기억 도구만 받던 실행은 없앴다([ADR-20261214 / memory-organize-all-areas](ADR-20261214-memory-organize-all-areas.md)). 프로필 처음 나누기만 격리한다.
- Date: 2026-12-04
- **대체된 부분(2026-12-14)**: "collection 마다 따로 열고 한 실행은 그 collection 만 읽고 쓴다" 는 [ADR-20261214 / memory-organize-all-areas](ADR-20261214-memory-organize-all-areas.md) 가 대체한다. 나머지는 그대로다
- **decision-type**: `architecture`
- **areas**: `memory`, `security`
- **현재 규칙의 원본**: [기억 저장 기준 설계](../features/memory/memory-capture-rules/design.md) 의 "하루 정리", "하루 정리 실행", "자동 보관"
- [ADR-20261203 / personal-knowledge](ADR-20261203-personal-knowledge.md) 의 처음 채우기 실행기를 다시 쓴다.

### 결정

**Control Plane 이 사용자마다 하루 한 번 여는 기억 정리 실행은 기본 비서의 profile 로 돌되, 사용자의 개인 기억 collection 마다 따로 열고, 한 실행은 그 collection 만 읽고 쓰며, 실행마다 새 Hermes session 을 쓰고 끝나면 그 session 을 지운다.**

- 살펴보기 실행기를 다시 쓰는 계기 `MEMORY_ORGANIZE` 이고 먼저 살펴보기가 아니다. 답은 대화에 남지 않는다. 어느 collection 의 실행인지와 그날의 진행은 실행 줄(`proactive_check`)과 그 줄의 collection 컬럼이 갖는다
- 그룹 기억과 개인 작업 지식은 보지 않는다
- 플러그인 도구는 위험도가 `READ` 이고 승인 방식이 `none` 인 것만 받는다
- 쓰기는 출처(옛 문서나 남은 제안)가 있어야 하고, 출처 없이 새로 만드는 쓰기는 받지 않는다
- 비밀값 치우기와 거절, 옛 대체 줄 지우기는 모델이 아니라 코드가 같은 실행기 안에서 한다

### 맥락

2026-12-04 사용자는 배포 때 한 번 정리를 두지 않고 하루 한 번 정리로 합치기, 보관, 남은 제안 처리, 비밀값 치우기를 모두 하게 정했다. 정리는 기본 비서가 받는 영역만이 아니라 모든 개인 기억 영역을 본다.
Hermes 는 실행마다 toolset 을 줄이지 못하고, 모델 호출은 Hermes 실행으로만 한다. 그래서 정리를 Hermes 실행으로 돌리고 남는 이력을 지운다.

### 대안 기각

- **모든 영역을 한 실행으로 돌리고 쓰는 collection 만 묶는다.** 모델이 다른 영역의 본문을 같은 collection 의 문서에 베껴 쓰는 것을 막지 못한다
- **기본 대화 session 에서 돌린다.** 정리에 읽은 기억 본문이 기본 비서의 다음 대화 이력에 남는다

### 결과

- 얻는 것: 사용자의 모든 개인 기억이 날마다 새 기준에 맞춰진다. 버리는 session 이라 기본 비서의 다음 실행 문맥에 남지 않는다
- 감당할 것:
  - Hermes 의 session 지우기는 기록 파일과 모델 오류 때의 요청 덤프를 지우지 않아, 정리에 읽은 기억이 운영 서버 디스크의 기본 비서 profile 아래 남을 수 있다. Hermes core 를 고치지 않으므로 공식 설정이 생길 때까지 감당한다
  - 모델 호출이 사용자마다 하루에 정리할 collection 수만큼이다
  - fos-ctx 가 보통 대화에서도 바깥 도구의 첫 호출마다 판정을 한 번 더 묻는다
  - fos-ctx 가 배포되기 전에는 정리 실행기를 열지 않아야 한다
- 확인 방법: 기억 저장 기준 설계의 "검증 전략" 의 REQ8
