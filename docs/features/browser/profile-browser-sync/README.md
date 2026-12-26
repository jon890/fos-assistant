# 원티드·LinkedIn 프로필 반영

상태: 구현됨

비서 웹의 대화에서 프로필 원고와 사이트의 지금 값을 비교해 변경 전후 표를 보인다. 사용자가 승인하면 "내 브라우저" 에서 칸을 넣고 다시 읽는다. LinkedIn 은 모든 절의 표를 보이고 처음 한 번만 확인받는다. 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 에 있다.

covers: `connectors/career/plugin/agent-skills/career-connector/SKILL.md`

플러그인의 선언과 오류 코드는 [플러그인 연결](../../connectors/connector/flow.md) 의 "커리어 플러그인 이전 설계" 와 "커리어 플러그인 오류 코드", 브라우저와 중계는 [사용자 브라우저](../user-browser/README.md) 가 갖는다.
원티드와 LinkedIn 의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다.

처음 볼 곳은 이렇다.

- 원티드: 공용 작업 지식의 `wanted-co-kr` playbook 과 범용 브라우저 도구
- LinkedIn 반영 순서: 에이전트 스킬 `career-connector` 의 "LinkedIn 프로필 반영" 절. 화면 조작은 [에이전트의 내 브라우저 조작](../agent-browser/README.md) 의 범용 도구가 한다.

## 남은 확인

배포 뒤 사람 계정으로 원티드와 LinkedIn 을 처음 반영해 보는 확인은 아직 하지 않았다. 확인 절차는 운영 저장소가 갖는다.
원티드 이력서 접근과 로그인 카드는 품질 묶음 `profile-browser-sync` 에서, LinkedIn 저장 확인은 `career-evidence` 에서 본다.

LinkedIn 의 한 번 확인은 실제 모델과 실제 화면으로 아직 보지 않았다. 볼 칸은 두 절을 고칠 때 한 번만 묻는지, 둘째 절에서 화면 값이 다르면 멈추는지, 로그인하고 돌아오면 다시 묻지 않고 남은 절을 넣는지, 그만두면 아무것도 저장하지 않는지다. 실제 공개 프로필은 사용자가 시킬 때만 바꾼다.
