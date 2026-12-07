# 원티드·LinkedIn 프로필 반영

상태: 구현됨

비서 웹의 대화에서 프로필 원고와 사이트의 지금 값을 비교해 변경 전후 표를 보이고, 사이트마다 한 번 승인받아 사용자의 「내 브라우저」 에서 칸을 넣고 다시 읽는 기능이다. 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖고, 이 파일은 지금 동작하는 것만 적는다.

covers: `connectors/career/plugin/src/wanted/`, `connectors/career/plugin/src/browser/`

플러그인의 선언과 오류 코드는 [플러그인 연결](../../connectors/connector/README.md) 의 「커리어 플러그인 이전 설계」 와 「커리어 플러그인 오류 코드」, 브라우저와 중계는 [사용자 브라우저](../user-browser/README.md) 가 갖는다.
원티드와 LinkedIn 의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 원티드 도구: `connectors/career/plugin/src/wanted/`
- LinkedIn 반영 순서: 에이전트 스킬 `career-connector` 의 "LinkedIn 프로필 반영" 절. 화면 조작은 [에이전트의 내 브라우저 조작](../agent-browser/README.md) 의 범용 도구가 한다.

## 남은 확인

설계의 세 PR(원티드 도구, 범용 "내 브라우저" 조작, LinkedIn 반영 지침)과 승인한 카드로 이어 가기가 모두 머지됐다.
배포 뒤 사람 계정으로 원티드와 LinkedIn 을 처음 반영해 보는 확인은 아직 하지 않았다. 확인 절차는 운영 저장소가 갖는다.
LinkedIn 저장 확인을 대화로 보는 문항은 기본 비서가 커리어 에이전트에게 맡기는 길을 타서 품질 묶음 `career-evidence` 에 둔다. 이 기능의 묶음 파일은 따로 없다.
