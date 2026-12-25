# 연결한 서비스를 기본 비서가 직접 쓰기 기술 설계

스펙: [spec.md](spec.md)

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 네 길이 모두 `ConnectionAttachments.attachReady` 를 부른다. 값 입력과 다시 확인은 `ConnectorConnectionController`, 단추 연결과 대화 카드는 `ConnectionReadyFollowUps` 다 |
| REQ2 | `needsShell` 이면 `SpecialistAgentCreator.createIfUnbound` 로 간다. `connector_connection.fields` 의 `homeAgent` 에 만든 에이전트 번호를 적고, 새로 만들기 전에 그 에이전트에 다시 붙인다. 사용자가 직접 떼어 붙은 곳이 없어지면 `detachedAgent` 에 뗀 에이전트 번호를 적고, 그 값이 있는 동안 저절로 만들거나 붙이지 않는다(`DETACHED_BY_OWNER`). 다시 붙이는 설치가 거절되지 않고 끝나거나 연결을 끊으면 지운다. 거절되면 그대로 남는다 |
| REQ3 | `ConnectionAttachments.retryMissing` 이 정의 어긋남 점검과 같은 예약으로 돈다. 실패 횟수와 까닭은 JVM 메모리에 두고 연결 읽기 응답의 `attachment` 로 낸다. 지금 붙어 있으면 실패 기록을 지우고, 다시 확인은 확인 결과와 상관없이 먼저 지운다 |
| REQ4, REQ5 | `AgentConnectionController` 가 기본 비서의 붙이기와 떼기를 `PRIMARY_AGENT_NO_CONNECTIONS` 로 거절한다. 독립 기능 플러그인이나 카탈로그에서 빠진 플러그인의 옛 바인딩만 뗄 수 있다 |
| REQ6 | 「맡길 수 있는 에이전트」 구역의 규칙이 이미 자기 도구가 있으면 맡기지 말라고 한다. 고칠 것이 없다 |
| REQ7 | `connector_list` 의 `thisAgent` 가 기다리는 중(`pending`)과 멈춤(`stopped`, 까닭은 `reason`)을 나눈다. 기다리는 중이면 남은 분을 `readyInMinutes` 로 준다([준비하는 중임을 알리기](../connector/flow.md#준비하는-중임을-알리기)). `ServiceConceptsInstructions` 와 도구 설명이 기다리는 중일 때만 몇 분을 말하게 한다 |
| REQ8 | 대화 도구는 PR1, 화면은 PR2, API 는 PR3 |

## 책임과 경계

- 서버는 어디에 붙일지와 언제 다시 붙일지만 정한다. 어떤 도구로 할지, 맡길지는 모델이 정한다.
- `ConnectorBindingService.bind` 와 `unbind` 는 기본 비서를 막지 않는다. 화면 요청만 컨트롤러가 거절한다. 저절로 붙이는 길이 같은 서비스를 쓰기 때문이다.
- Control Plane 은 플러그인 이름을 보지 않는다.

## 실패와 일관성

| 때 | 처리 |
| --- | --- |
| 같은 연결로 두 요청이 겹치거나 예약과 겹친다 | 사용자와 플러그인마다 JVM 잠금 안에서 바인딩을 다시 읽는다. Control Plane 한 대 전제다 |
| 첫 설치 호출이 실패해 바인딩 줄만 남았다 | 다음 주기에 같은 줄의 설치를 다시 보낸다. 세 번 실패하기 전에는 응답이 이 줄을 준비하는 중으로 준다. 보내기 전에 앞선 실패 표시를 비워 그동안 멈춘 연결로 보이지 않게 한다 |
| 카탈로그를 읽지 못한다, 접근이 철회됐다, 기본 비서가 없다 | 세지 않고 건너뛴다 |
| 자리를 읽은 뒤 사용자가 연결을 끊었다 | 붙이지 않는다. 실패로 세지 않는다 |
| Control Plane 을 다시 띄웠다 | 실패 횟수를 처음부터 센다. 멈췄던 연결도 세 번 더 붙여 본다 |

## 도구 수

기본 비서에서 서비스를 떼던 까닭은 비서에 도구 90개가 붙었을 때 Hermes 의 도구 검색이 한국어로 도구를 찾지 못한 것이었다.
Hermes 소스에서 확인한 것은 이렇다.

- 도구 검색은 영문과 숫자만 낱말로 센다. 한국어 검색은 지금도 되지 않는다.
- 대신 미뤄 둔 도구의 이름과 설명 앞 80자가 목록으로 모델에게 간다. 모델은 검색 없이 그 목록에서 도구를 고를 수 있다.
- 목록에는 상한이 있다. 4,000토큰과 문맥의 5% 가운데 작은 쪽이고, 넘으면 이름만, 그래도 넘으면 도구가 많은 서버부터 개수만 보인다.

Control Plane, GitHub, Gmail, 토스증권, 구글 캘린더를 함께 붙이면 목록이 약 3,100토큰이고 도구 40개쯤을 더 붙일 수 있다. 글자 수를 4로 나눈 어림값이다. 비서의 입력은 실행마다 약 1,400토큰 늘어난다(어림값).
커리어를 뺀 모든 플러그인의 도구 설명은 영어 요지 한 문장으로 시작한다. 앞 80자와 검색이 모두 그 문장을 쓴다. `hermes/tests/connectors/test_connectors_contract.py` 가 지킨다.

## 다른 기능에 주는 영향

| 기능 | 달라지는 것 |
| --- | --- |
| 아침 브리핑 | 기본 비서에 붙은 서비스를 직접 읽는 길을 이미 갖고 있어 코드는 그대로다 |
| 새벽의 할 일 제안 | 입력에 「직접 읽을 서비스」 를 더했다. 근거가 맡긴 일의 결과 대신 비서가 읽은 출처 글이 된다 |
| 플러그인의 정기 작업 | 붙은 에이전트가 기본 비서면 비서가 직접 돌린다. 코드는 그대로다 |
| 메일 감지 | 바인딩마다 켜는 설정이라 비서에 새로 붙은 연결에서는 꺼진 채 시작한다 |
| 승인 | 위험도와 상시 허락은 연결에 묶여 있어 그대로다 |

## 옮기는 방법

코드로 옮기지 않는다. 배포 뒤 이렇게 한다.

1. 배포 전에 담당 목록, 연결, 메일 감지, 예약 작업을 적어 둔다.
2. 배포하고 다음 점검 주기가 지나면 준비된 연결이 비서에도 붙는다. 옛 담당의 연결은 그대로다.
3. 사용자가 고른 옛 담당을 지운다. 실행이나 주문이 도는 중이면 거절되므로 끝난 뒤에 지운다. 지난 대화와 기록은 "지운 에이전트" 로 남고, 연결 값과 상시 허락도 남는다. 성격과 기억 설정은 지워진다.
4. 하나에만 붙는 토스증권은 옛 담당에서 떨어진 뒤 다음 주기에 비서에 붙는다.
5. 메일 감지를 쓰던 사용자는 비서에서 다시 켠다.

배포 전에 이미 떨어진 독립 기능 에이전트는 기록이 없어, 다음 연결에서 에이전트가 한 번 더 생길 수 있다.

## PR 나눔

| PR | 내용 |
| --- | --- |
| PR1 | 서버의 붙이기와 다시 붙이기, 독립 기능 에이전트 다시 쓰기, `connector_attach` 삭제, Gmail 도구 설명, 새벽 제안의 입력 |
| PR2 | 담당을 만들고 권하는 화면 삭제, 비서 상세와 연결 안내의 문구, 멈춘 까닭 보이기 |
| PR3 | `POST /api/v1/connections/{id}/specialist` 와 화면용 만들기, 떼고 되돌리기 삭제. `autoSpecialist` 를 붙였는지와 까닭만 담는 `attachment` 로 바꾸기, 토스증권 도구 설명 |

PR1 만 배포된 동안에는 비서에 붙은 연결에도 옛 화면의 만들기 제안이 보인다. PR2 와 함께 배포한다.

## 검증 전략

| ID | 검사 |
| --- | --- |
| REQ1-REQ3 | `ConnectionAttachmentsTest`, `ConnectorConnectionControllerTest`, `ConnectorOAuthCompleteAttachmentTest`, `SpecialistAgentCreatorTest` |
| REQ4, REQ5 | `AgentConnectionControllerTest` |
| REQ7 | `ConnectorListingsTest`, `ServiceConceptsInstructionsTest` 와 실제 모델 확인 |
| REQ3, REQ4, REQ8 의 화면 | `connector-onboarding.test.ts`, 브라우저 `connector-onboarding.spec.ts`, `skill-delegation.spec.ts` |
| REQ6 | 실제 모델 확인. Control Plane, GitHub, Gmail, 토스증권을 비서에 모두 붙인 상태에서 칸마다 3번 돌린다 |

## 결정 기록 연결

[ADR-20261224 / primary-uses-connections](../../../adr/ADR-20261224-primary-uses-connections.md) 가 되돌리기 어려운 결정을 갖는다.
