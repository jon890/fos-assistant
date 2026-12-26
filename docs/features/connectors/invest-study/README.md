# 투자 자료를 찾아 온톨로지에 제안으로 남기고 새 후보 찾기

상태: 일부 구현

covers: `connectors/tossinvest/skills/investment-study/SKILL.md`, `backend/quality/src/main/resources/quality/bundles/invest-study.json`, `infra/local/fake-plugins/stdio.js`

사용자가 투자에 관해 물으면 비서가 [금융 워크벤치](../financial-workbench/README.md)에 쌓인 것을 먼저 읽고, 모자란 것만 사이트와 공시, 시세에서 찾는다. 새로 배운 것은 사용자가 승인할 제안으로만 올리고, 쌓인 변화와 병목이나 많이 빠진 섹터에서 새 후보를 찾는다.

- 요구와 사용자 결정은 [스펙](spec.md), 규칙을 두는 곳과 확인 방법은 [설계](design.md), 그림은 [흐름](flow.md)이 갖는다.
- 사이트마다의 요령은 이 저장소에 두지 않는다. [작업 지식](../../memory/task-knowledge/README.md)의 공용 playbook 으로 사용자 승인을 받아 등록한다.
- 실제 LLM 확인은 로컬 스택의 [로컬 가짜 플러그인](../../../../infra/local/README.md#로컬-가짜-플러그인)와 지어낸 글로 한다.
