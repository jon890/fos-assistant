# 브라우저 공통 요령

상태: 구현됨

covers: `docs/features/browser/browser-playbook/spec.md`, `docs/features/browser/browser-playbook/design.md`

어느 사이트에서나 통하는 브라우저 조작 요령(먼저 화면 읽기, 가린 팝업 닫기, 접힌 메뉴와 "더 보기", 누른 뒤 다시 읽어 확인, 막혔을 때 사람에게 넘기는 기준)을 [작업 지식](../../memory/task-knowledge/README.md) 의 공용 playbook 에 "브라우저 공통" 항목 하나로 두고, 비서가 브라우저로 일하기 전에 읽게 하는 기능이다.
요구와 결정은 [스펙](spec.md) 이, 저장 자리와 배포 정리, 읽은 비율 계산, PR 나눔은 [설계](design.md) 가 갖는다. 서버(PR1)와 관리자 품질 화면의 읽은 비율 칸(PR2)을 구현했다. 품질 화면의 "브라우저 일에서 공통 요령을 먼저 읽은 비율" 칸이 `GET /api/v1/admin/quality/browser-guide` 의 주별 값을 그린다.

지금 이 요령은 사이트 playbook 마다 되풀이되고 브라우저 도구 설명에도 섞여 있다. 브라우저 도구는 [에이전트의 내 브라우저 조작](../agent-browser/README.md) 이, 사이트별 요령과 관리자 편집, 고침 제안은 [작업 지식](../../memory/task-knowledge/README.md) 이 갖는다.
