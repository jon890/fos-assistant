# 평가 사용자를 실제 사용자처럼 쓰기

상태: 일부 구현

covers: `docs/features/admin/evaluation-user-access/spec.md`

평가 전용 사용자가 사람처럼 일반 API 와 화면으로 들어와, 운영 쪽 자동 테스트가 사람 계정 없이 실제 경로를 끝까지 돌릴 수 있게 하는 기능이다. 첫 대상은 파일 공간 지우기 왕복이다. 요구와 결정은 [스펙](spec.md) 이, 구현할 자리와 같은 PR 에서 고칠 문서는 [기술 설계](design.md) 가 갖는다.
평가 전용 사용자를 만들고 숨기는 규칙은 [에이전트 품질](../agent-quality/README.md) 기능이 갖는다.
Control Plane 쪽은 구현했다. 남은 것은 배포 뒤 운영 저장소가 평가 사용자로 한 번 하는 파일 공간 지우기 왕복(스펙 REQ6)이다.
