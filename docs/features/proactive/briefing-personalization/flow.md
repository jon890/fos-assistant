# 아침 브리핑 맞춤 지침과 웹 서비스 읽기 흐름

대조: 2026-12-13 (main b068c39aaa)

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  settings[아침 브리핑에서 지침과 서비스를 설정한다]:::user
  input[기본 지시에 날짜와 요일, 전체 지침과 켠 서비스의 지침을 더한다]:::server
  read{켠 웹 서비스마다 읽기를 시도한다}:::server
  card[다른 소식과 함께 브리핑에 담는다]:::result
  login[로그인 필요와 이어 하기를 표시한다]:::result
  resume[이어 하기를 눌러 대화에서 로그인한다]:::user
  retry[해당 서비스만 다시 읽어 대화로 알린다]:::result
  settings --> input --> read
  input -->|웹 서비스 없음| card
  read -->|성공| card
  read -->|오류나 시간 초과는 읽기 실패로 표시| card
  read -->|저장한 로그인으로도 접속 실패| login --> resume --> retry
  classDef user fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
  classDef server fill:#fef3c7,stroke:#b45309,color:#78350f
  classDef result fill:#dcfce7,stroke:#15803d,color:#14532d
```

## 지침을 적용할 때

서비스를 끄면 지침은 저장해 두고 브리핑에서 뺀다. 다시 켜면 저장한 지침을 쓴다. 전문 에이전트에게 일을 맡길 때는 그 에이전트에 연결된 서비스 중 켜 둔 서비스의 지침만 전달한다.

## 웹 서비스를 읽을 때

저장한 로그인에서 사이트를 고르거나 주소를 입력하고 ‘무엇을 읽을지’를 적는다. 비서는 브리핑이 연 탭에서 등록한 사이트와 로그인 화면만 다룬다. 일정을 보려고 날짜 탭을 누를 수 있지만 글을 쓰거나 제출할 수는 없다. 처음 익힌 읽기 요령은 작업 지식에 남긴다.

읽기에 실패하면 해당 서비스에 ‘읽지 못했어요’라고 표시하고 나머지 소식은 그대로 전한다. 실패한 서비스만 있어도 브리핑을 남긴다. 로그인이 풀린 경우 설정에 나타나는 ‘로그인 필요’ 표시는 다음 읽기에 성공하면 사라진다.

[기능과 배포 후 확인 결과](README.md), [아침 브리핑 공통 흐름](../proactive/flow.md#아침-브리핑)
