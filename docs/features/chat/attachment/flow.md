# 사진 첨부와 결과물 흐름

사용자가 사진과 파일을 올려 보낸 때부터 에이전트가 그것을 읽고 HTML 결과물을 만들어, 사용자가 패널로 열고 보관 기간이 지나 지워질 때까지의 흐름이다.

대조: 2026-12-09 (main a409233768)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md) 이 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  pick[사진이나 파일을 고르면 곧바로 올린다]:::web
  upload[대화 주인을 확인하고 원본과 줄인 사본을 사용자 폴더에 쓴다]:::cp
  send[글과 첨부 번호로 보낸다]:::web
  check[번호가 이 대화의 것인지 보고 결과물 폴더를 만든다]:::cp
  input[결과물 폴더 단락과 사진 자리를 붙이고 이번 사진의 사본을 이미지로 넣는다]:::cp
  read[에이전트가 사진을 보고 답을 쓴다]:::hermes
  inspect[지난 사진은 attachment_inspect 로 원본이나 영역을 다시 받는다]:::cp
  observe[관찰을 저장하고 사용자가 정정한다]:::cp
  write{결과물 쓰기 길}:::hermes
  mcp[artifact_write 로 HTML 과 사진 저장을 요청한다]:::cp
  file[파일 도구로 결과물 폴더에 직접 쓴다]:::hermes
  bind[turn 이 시작한 뒤 바뀐 HTML 을 답에 묶는다]:::cp
  panel[답 아래 파일 줄을 누르면 패널이 스크립트 없이 연다]:::web
  purge[삭제 요청이나 보관 기간이 지나면 읽기를 막고 파일을 지운다]:::cp

  pick --> upload --> send --> check --> input --> read
  read <--> inspect
  read -.-> observe
  read --> write
  write -- 도구 있음 --> mcp --> bind
  write -- 파일 도구만 --> file --> bind
  bind --> panel
  upload -.-> purge
  bind -.-> purge

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 올리기와 보내기 | 화면, Control Plane | [사진을 보낼 때](#사진을-보낼-때), [사진 첨부](#사진-첨부), [대화 문서 첨부](#대화-문서-첨부) |
| 실행 입력 | Control Plane | [실행 입력에 사진을 싣는 법](#실행-입력에-사진을-싣는-법), [원본과 영역을 자동 조회할 때](#원본과-영역을-자동-조회할-때) |
| 관찰 저장과 정정 | Control Plane | [관찰 저장과 사용자 정정](#관찰-저장과-사용자-정정), [같은 조건의 제출과 응답 검사](#같은-조건의-제출과-응답-검사), [합성 사진 검증](#합성-사진-검증) |
| 결과물 쓰기와 묶기 | Hermes, Control Plane | [결과물 파일](#결과물-파일), [에이전트에게 알리는 법](#에이전트에게-알리는-법), [답에 묶는 법](#답에-묶는-법), [결과물을 MCP 로 쓸 때](#결과물을-mcp-로-쓸-때) |
| 패널로 보기 | 화면 | [결과물 파일을 볼 때](#결과물-파일을-볼-때), [같은 대화의 첨부 사진을 부를 때](#같은-대화의-첨부-사진을-부를-때) |
| 지우기 | Control Plane | [삭제 요청과 접근 차단](#삭제-요청과-접근-차단), [파일을 읽고 지울 때](#파일을-읽고-지울-때), [보내지 않은 첨부의 하루 정리](#보내지-않은-첨부의-하루-정리), [보관 기간이 지난 파일을 지울 때](#보관-기간이-지난-파일을-지울-때) |

## 멈춤과 실패

- 사진이 모두 올라가야 메시지를 보낸다. 형식, 상한, 디렉터리 쓰기 실패로 올리기가 거절되는 갈래는 [갈리는 지점(사진 첨부)](#갈리는-지점사진-첨부) 가 갖는다.
- 삭제 요청을 커밋한 첨부는 파일이 남아 있어도 원본 읽기, 실행 입력, 다시 조회에 쓰지 않는다.
- 남의 대화의 첨부와 결과물은 없는 것과 같은 응답을 준다. 보관 기간이 지난 것은 화면이 볼 수 없다고 알린다.

## 삭제 요청과 접근 차단

파일을 지우기 전에 최초 삭제 요청을 DB에 커밋한다.
요청 뒤에는 파일이 남아 있어도 원본 읽기, native inspect, 메시지 연결과 실행 입력에 사용할 수 없다.
미전송 개수에서도 빼며 사진 전체 순번은 유지한다.
decode 전후와 plugin 변환 뒤의 검사는 엔티티 캐시 대신 최신 SQL 상태를 읽는다.
원본 스트림을 연 뒤 응답 직전에도 상태를 다시 확인한다.
근거는 [ADR-20261010 / attachment-deletion-request](../../../../backend/docs/adr/ADR-20261010-attachment-deletion-request.md)이다.

`ChatContentMutationCoordinator`는 트랜잭션 밖에서 시작하여 데이터 주인의 사용자, 대화, 첨부 ID 순으로 잠근다.
READ_COMMITTED 새 트랜잭션에서 주인과 대상 상태를 다시 확인한다.
다중 사용자 정리는 대상 하나마다 독립 커밋한다.
대화 purge는 session과 파일 삭제 전에 같은 진입점에서 요청을 커밋한다.
최종 DB 정리도 이 진입점을 거치며 `ConversationPurgeWriter`는 단독으로 호출할 수 없다.
첨부와 대화 삭제의 첫 callback은 관찰도 함께 지우고, 참조하는 원고 revision의 본문과 key를 무효화한다.
대화 purge는 첨부를 참조하지 않는 원고도 모두 무효화한 뒤 session과 파일을 지운다.
파일과 session 작업이 실패해도 관찰과 원고 본문을 다시 꺼낼 수 없다.
첨부 ID를 지정한 변경은 업로더와 대화 주인이 같은지 확인한다.
대화 전체를 대상으로 하는 변경은 현재 대화 주인을 확인하고, 업로더가 다른 첨부도 함께 정리한다.

실패와 재시작, 요청과 완료 시각의 의미는 [저장 모델](../../../../backend/docs/data-schema.md#첨부-삭제-요청)이 갖는다.

## 관찰 저장과 사용자 정정

`MediaObservationService`는 보낸 첨부의 관찰을 저장하고 목록으로 읽는 동기 서비스다.
REST 조회·사용자 정정과 서명된 MCP 조회·기록을 제공한다.
전용 UI와 실제 분석 호출은 아직 제공하지 않는다.
사진과 함께 관찰을 지우는 이유는 [관찰 보관 ADR](../../../../backend/docs/adr/ADR-20261204-media-observation-retention.md), 본문 저장의 근거는 [관찰 암호화 ADR](../../../../backend/docs/adr/ADR-20261204-media-observation-body-encryption.md)에 있다.

쓰기 전에 현재 대화 주인과 업로더, 삭제·만료 상태를 확인하고 원본의 SHA-256과 크기를 직접 계산한다.
사용자·대화·첨부 잠금을 잡은 같은 트랜잭션에서 관찰 revision과 암호화한 본문, 요청 UUID와 hash를 한 줄에 저장한다.
응답 직전 최신 SQL과 시계를 다시 확인한다.

| 제출과 조회 | 결과 |
| --- | --- |
| 새 UUID와 현재 revision | revision을 하나 늘린다. 분석 조건이 최신 완료 결과와 같아도 같다 |
| 같은 UUID와 같은 내용 | 최초 수락한 revision과 서버 관측 시각을 반환한다. 이후 revision은 바꾸지 않는다 |
| 같은 UUID와 다른 내용, 새 UUID와 오래된 revision | 현재 revision만 담은 409다 |
| 현재 USER 정정에 새 MODEL 제출 | revision이 맞아도 409다. 과거 UUID 재시도는 원래 revision만 읽는다 |
| 같은 크기로 원본을 교체 | 신규·기존 UUID 쓰기는 409다. 목록은 현재 지문과 NEEDS_REVIEW/CONTENT_UNAVAILABLE를 내며 본문은 없다 |
| 새 본문을 암호화할 수 없음 | 503으로 거절하고 관찰 줄을 되돌린다 |
| 본문 복호화·JSON 검증 실패 | 본문 없이 NEEDS_REVIEW/CONTENT_UNAVAILABLE다. USER 출처는 유지한다 |
| PROCESSING이 15분 지남 | 목록에서 NEEDS_REVIEW/ANALYSIS_STALE로 해석한다. DB revision은 바꾸지 않는다 |
| 관찰 없는 유효 첨부 | NOT_ANALYZED와 revision 0이다. 조회만으로 행을 만들지 않는다 |
| 삭제·만료·소유 불일치 첨부 | 목록에는 첨부 ID와 전체 순번, UNAVAILABLE만 남는다 |

목록은 미전송 첨부를 빼고 메시지와 position 순서로 최대 100개를 낸다.
삭제된 첨부도 전체 순번에 포함한다. cursor는 직전 첨부 ID이며 자기 대화의 유효한 보낸 첨부여야 한다.
summary와 claim·uncertainty의 글자 수는 Unicode code point로 세고 관찰 JSON은 UTF-8 32KiB로 제한한다.
관찰은 원본 첨부보다 오래 보관하지 않는다.

### 첨부 원본 조회

`AttachmentService`는 대화 주인과 업로더, 전송, 삭제, 만료 상태를 확인하고 원본 읽기 전후의 SQL 재검증을 맡는다.
`AttachmentInspection`은 표시 크기와 영역 디코딩, 개요, GIF/WebP용 원본 bytes의 크기와 MIME magic 검사를 맡는다.
원본 읽기는 같은 패키지에서만 호출하며, 권한 판정과 Clock, 트랜잭션 경계는 서비스가 유지한다.

### 첨부 관찰

첨부 관찰의 권한, 원본 검사와 CAS/USER 보호는 `MediaObservationService`가 맡는다.
`MediaObservationBodies`는 `crypto.domain.TextCipher`로 본문 한 칸을 암호화하며 메시지의 owner 캐시는 사용하지 않는다.
저장과 삭제는 기존 `ChatContentMutationCoordinator`의 사용자, 대화, 첨부 잠금에 참가한다.
`MediaObservationCleaner`의 참가 메서드는 MANDATORY이며 첨부, 대화 삭제의 사전 callback에서 호출한다.
만료 정리는 대상마다 별도 coordinator 트랜잭션을 연다. [관찰 저장](#관찰-저장과-사용자-정정)이 서비스 범위를 갖는다.

`MediaObservationService.record`는 요청 UUID 로 그 요청이 만든 관찰 줄을 찾아 재시도에 답하고, 새 요청이면 새 revision 을 저장한다.
완료 결과 재사용은 없다. 까닭은 [ADR-20261204 / media-observation-revision](../../../../backend/docs/adr/ADR-20261204-media-observation-revision.md)가 갖는다.

## 같은 조건의 제출과 응답 검사

완료 결과 재사용은 없다. 같은 분석 조건의 다른 실행 제출도 새 revision을 만든다. 까닭은 [ADR-20261204 / media-observation-revision](../../../../backend/docs/adr/ADR-20261204-media-observation-revision.md)가 갖는다.
provider 또는 model을 확인하지 못한 제출은 대문자 예약 표식 `UNKNOWN`을 쓴다.
executionId를 가짜 provider/modelVersion이나 promptVersion에 넣거나 USER 출처로 바꾸어 미확인 정체성을 숨기지 않는다.

실제 모델 호출을 생략하거나 새 분석을 실행하는 표면은 제공하지 않는다.
응답 전에 접근을 확인하고 새 원본 스트림에서 SHA와 크기를 검사한 뒤 스트림을 닫는다.
그 다음 최신 SQL로 소유·삭제·만료 상태를 다시 확인하고 현재 시계와 관찰 만료 시각을 확인한다.
원본 읽기 중 커밋한 삭제 요청이나 소유 변경도 본문 응답을 막는다.
마지막 검사 뒤에 발생하는 외부 파일 변경까지 원자적으로 막지는 않는다.

### 관찰 API와 MCP 연결

REST 조회·사용자 정정, MCP 조회·기록과 페이지·제출 본문 검사는 구현되었다.
`MediaObservationService.list/record`를 그대로 호출한다.
API는 기존 저장 서비스와 암호화, 삭제 장벽을 사용한다.

MCP record의 provider/model은 UNKNOWN이며 응답의 sourceAssurance는 MODEL_UNVERIFIED다.
다른 실행의 새 UUID는 제출한 새 본문과 revision을 저장하며 같은 UUID 재시도는 처음 수락한 결과를 반환한다.
list와 USER 정정 REST는 기존 조회와 USER 보호 계약을 유지한다.

사진 업로드·전송과 Hermes의 native 이미지 입력은 기존 경로를 유지한다.
에이전트는 현재 대화의 관찰을 읽고 필요한 사진을 기존 `attachment_inspect`로 확인한 뒤 모델 관찰을 제출한다.
새 도구는 provider를 호출하거나 분석 완료를 자동 기록하지 않는다.
원고·미리보기·승인된 네이버 임시저장은 별도 흐름이며 이 연결만으로 전체 흐름이 완성되지는 않는다.

```mermaid
sequenceDiagram
    participant U as 사용자
    participant C as Control Plane
    participant H as Hermes
    U->>C: 사진 업로드 후 메시지 전송
    C->>H: 기존 native 이미지 입력
    H->>C: list_media_observations
    C-->>H: 현재 대화의 관찰 페이지
    alt 관찰이 없거나 확인 범위가 부족함
        H->>C: 기존 attachment_inspect
        C-->>H: 권한을 확인한 native 이미지
        H->>H: 기존 provider 경로로 사진 확인
        H->>C: record_media_observation
        alt 현재 revision과 UUID가 유효함
            C-->>H: 최초 수락 revision
        else USER 정정 또는 revision 충돌
            C-->>H: 현재 revision만 담은 오류
        end
    else 삭제 또는 만료
        C-->>H: 본문 없는 UNAVAILABLE
    end
    Note over U,H: 이후 원고·미리보기·승인된 임시저장은 별도 구현 범위
```

#### 공개 경로와 페이지

REST의 기준 경로는 `/api/v1/chat/conversations/{conversationId}/media-observations`다.
대화의 공개 UUID를 `ConversationAccess.requireOwnId(CurrentUser, UUID)`로 내부 `Long` ID로 바꾼다.
첨부 `assetId`는 양의 Long을 담은 십진 문자열이며 UUID가 아니다.
모델 도구에는 사용자, profile과 대화 식별자 인자를 두지 않는다.

| 표면 | 입력 | 응답 |
| --- | --- | --- |
| REST GET | `afterAssetId?: string`, `limit?: integer` | `{items,nextAfterAssetId}` |
| REST PUT `/{assetId}` | `{expectedRevision,requestId,observation}` | 단일 관찰 응답 |
| MCP list_media_observations | GET과 같은 선택 인자 | ExternalData로 감싼 페이지 JSON |
| MCP record_media_observation | `{assetId,expectedRevision,requestId,observation}` | ExternalData로 감싼 단일 관찰 JSON |

새 API의 limit은 1부터 30까지이며 기본은 30이다. 서비스의 기존 1부터 100까지 제한은 그대로 둔다.
페이지는 최대 30항목이며 포함한 observation JSON의 UTF-8 크기 합은 32KiB 이하이다.
메타데이터와 ExternalData 안내문은 이 본문 예산에 포함하지 않는다.
각 본문은 서버 evidence를 붙인 저장형 JSON으로 크기를 계산한다.
다음 본문이 예산을 넘기면 그 항목 직전에서 끝내고 실제 반환한 마지막 assetId를 cursor로 낸다.
limit+1개를 서비스로 읽어 다음 항목을 확인하며 마지막 페이지의 cursor는 null이다.
단일 본문은 저장 상한 이내이므로 첫 항목은 항상 진행한다.
반환하지 않은 항목을 cursor로 건너뛰거나 본문을 잘라 내지 않는다.
빈 대화는 빈 items와 null cursor이며 조회로 행을 만들지 않는다.

항목은 기존 MediaObservationView의 `assetId,ordinal,sourceFingerprint,revision,status,observation,provenance,expiresAt,errorCode`와
새 응답 칸 `sourceAssurance`를 갖는다. 누락 가능한 칸은 null이다.
UNAVAILABLE은 ID·순번·상태만 의미가 있고 나머지는 null이다.
보낸 첨부, 순번, cursor 소속, 업로더·대화 주인, 삭제·만료와 응답 직전 상태는 기존 서비스로 판정한다.

#### 제출과 정정

requestId는 정규 UUID 문자열이고 expectedRevision은 0 이상의 JSON 정수다.
모르는 칸은 최상위와 중첩 객체에서 거절한다. 소수·문자열 정수와 overflow도 거절한다.
observation은 `status,summary,claims,uncertainties,coverage,errorCode`만 받는다.
evidence, provenance와 실행·provider·model·버전·시각은 제출 인자가 아니다.
서버가 evidence를 만들고 기존 MediaObservationInput.validate를 적용한다.

| 본문 | 기존 검증과 새 표면의 제한 |
| --- | --- |
| summary | 선택 문자열, Unicode code point 최대 2,000자 |
| claims | 최대 50개. `{kind,text,confidence,evidence}`. text와 evidence 문자열은 각각 최대 500자, 근거 배열은 비어 있지 않음 |
| uncertainties | 최대 30개. 문자열마다 비어 있지 않고 최대 500자 |
| coverage | `{mode,region?,frame?}`. ORIGINAL, OVERVIEW, CROP, FIRST_FRAME 중 하나 |
| region | CROP에만 `{x,y,width,height}`. 유한 수, 양의 크기, 정규화 좌표 0~1 경계 |
| frame | FIRST_FRAME에만 정수 0 |
| status | NOT_ANALYZED와 UNAVAILABLE은 조회 전용. PARTIAL에는 uncertainty가 필요하고 SUCCEEDED에는 없어야 함 |
| FAILED | 대문자 오류 코드만 받음. summary·claims·uncertainties·coverage·evidence는 없음 |

REST PUT은 로그인한 대화 주인의 USER_CORRECTION만 저장한다.
정정은 SUCCEEDED 또는 PARTIAL이며 claim의 kind는 USER만 받는다.
MCP record는 MODEL_RESULT이며 claim의 kind는 VISUAL 또는 OCR만 받는다.
confidence는 CONFIRMED 또는 UNCERTAIN으로 제출자의 판단이다. 서버가 사실을 검증했다는 뜻은 아니다.
MCP는 PROCESSING, SUCCEEDED, PARTIAL, FAILED, NEEDS_REVIEW를 받으며 기존 상태별 검증을 그대로 적용한다.
FAILED 외의 evidence는 서버가 MODEL_RESULT와 origin 실행 ID 문자열 또는 USER_CORRECTION과 같은 문자열로 만든다.
FAILED의 evidence는 null이다.
정정 REST는 USER 이후 MODEL 보호를 공개 API에서 확인하기 위해 같은 관심사에 넣는다. UI는 만들지 않는다.

#### 출처의 검증 범위

진행 중 AgentExecution.provider/model은 요청값이거나 미확인 값이며 native 자식의 실제 분석 경로라는 증거가 아니다.
새 MCP는 이 두 칸을 모델 인자로 받지 않는다.
현재 저장 검증이 비어 있지 않은 provider/model을 요구하므로 두 저장 칸에는 명시적인 미확인 표식 UNKNOWN을 쓴다.
이 표식은 실제 provider나 모델의 이름이 아니다. 새 응답도 UNKNOWN을 그대로 내며 버전은 null이다.

| 출처 칸 | 정하는 주체와 검증 범위 |
| --- | --- |
| kind | 서버가 REST는 USER_CORRECTION, MCP는 MODEL_RESULT로 고정함 |
| executionId | 서명·session 등록으로 찾은 origin ID. native 자식은 독립 FOS 실행 ID가 없어 부모 origin에 연결됨 |
| provider, model | 새 MCP에서는 UNKNOWN. 요청 모델·부모 모델·모델 자기 선언으로 실제 경로를 추정하지 않음 |
| providerVersion, modelVersion | 관측하지 못했으므로 null |
| schemaVersion, promptVersion | 서버 상수 1과 media-observation-v1. 제출 프로토콜 버전이며 실제 분석 prompt의 증거가 아님 |
| observedAt | 저장 서비스가 고정한 최초 수락 revision의 서버 시각 |
| sourceFingerprint | 저장 서비스가 원본에서 직접 계산한 SHA-256 |
| 관찰 본문과 coverage | 모델 또는 사용자 선언. native 원본 전체 확인이나 OCR 정확도를 서버가 검증한 결과가 아님 |

USER 정정의 실행·provider·model과 각 버전은 모두 null이다.
sourceAssurance는 observation이 null이면 provenance가 남아 있어도 null이다.
본문이 있을 때 USER는 USER_CORRECTION, MODEL은 MODEL_UNVERIFIED다.
원본 교체·복호화 실패·본문 검증 실패는 NEEDS_REVIEW와 CONTENT_UNAVAILABLE, null observation으로 반환되므로 assurance도 null이다.
본문이 남은 ANALYSIS_STALE 또는 NEEDS_REVIEW는 출처 kind에 따른 assurance를 유지한다.
현재 schema에 실제 provider 검증 표시가 없으므로 기존 MODEL_RESULT도 보수적으로 MODEL_UNVERIFIED로 낸다.
SYNTHETIC_MEASUREMENT는 제출할 수 없다. 합성 fixture 품질과 실제 모델 품질은 구분한다.
UNKNOWN 조합을 검증된 provider 결과로 해석하지 않으며 provider 호출 생략·재분석 방지·100% 정확도는 제공하지 않는다.
다른 실행에서 같은 사진·coverage를 제출해도 UNKNOWN MODEL은 새 요청 UUID마다 해당 실행의 새 본문을 저장한다.
다른 실행 결과를 재사용하지 않는 회귀가 이 계약을 지킨다.
provider/model 버전이나 promptVersion에 실행 번호를 넣거나 USER provenance로 위장하지 않는다.

#### 권한과 오류

기존 McpCallerResolver.resolve와 v1 HMAC 서명을 그대로 사용한다.
caller.originExecution().conversationId()만 쓰며 모델 본문을 서명된 것으로 취급하지 않는다.
등록된 native 자식은 부모 turn이 끝나도 같은 origin을 유지한다. 최근 실행으로 바꾸지 않는다.
새 도구는 호출 직전과 응답 직전에 최신 origin·루트 취소, 현재 session 등록,
사용자 허용 상태와 origin 에이전트의 enabled·삭제·공개 범위·hermesProfile을 다시 확인한다.
에이전트의 현재 hermesProfile은 origin.profileName과 같아야 한다.
현재 main에 별도 사용자-profile 바인딩 표는 없으며 에이전트의 profile 연결이 이 검사 근거다.
토큰 폐기는 기존 인증의 401이며 사용자 JWT는 MCP 인증을 대신하지 않는다.
읽기 전용 살펴보기는 list만 허용한다. record는 쓰기 허용 여부와 관계없이 살펴보기에서 차단한다.

| 조건 | REST | MCP |
| --- | --- | --- |
| JSON 파싱 실패 | controller 한정 고정 400 VALIDATION_FAILED | HTTP 200, JSON-RPC -32700, id=null, 고정 Parse error |
| 유효 JSON의 인자, 중첩 본문, 크기 위반 | 400 VALIDATION_FAILED | [인자 오류](../../platform/mcp/flow.md#인자-오류) 도구 결과(`isError` 참, `code` 는 `invalid_params`), 고정 문구 |
| 없는 대화·남의 대화·다른 대화 첨부/cursor | 404 CONVERSATION_NOT_FOUND | isError와 같은 공개 오류 코드 |
| 없는 cursor, 미전송 cursor | 400 VALIDATION_FAILED | 인자 오류 도구 결과 |
| 삭제·만료·미전송 첨부에 쓰기 | 기존 서비스의 410 ATTACHMENT_GONE | isError와 같은 코드 |
| revision·UUID 내용 충돌·USER 이후 MODEL | 409 MEDIA_OBSERVATION_CONFLICT, message는 revision=N | isError와 코드, currentRevision, `next` 만 포함 |
| 암호화 불가 | 503 MEDIA_ENCRYPTION_UNAVAILABLE | isError와 같은 코드 |
| 서명·origin·session·취소·현재 권한 불일치 | 해당 없음 | 기존 MCP_CALL_CONTEXT_INVALID와 같은 고정 결과 |

MCP 의 `isError` JSON 은 `next` 칸에 「다음 방법: …」 이나 「사용자에게 바로 알린다.」 한 줄을 둔다. 충돌은 다시 읽고 고치기, 내부 오류는 다른 도구나 잠시 뒤 다시가 다음 방법이고 나머지는 바로 알림이다. 기준은 [도구 실패 뒤 다른 방법 설계](../../agent/tool-fallback/design.md) 의 「바꾸는 실패 글」 이다.

저장은 기존 사용자·대화·첨부 잠금 안에서 선형화된다.
실행 취소·접근 철회는 그 잠금과 함께 커밋되는 계약이 아니다.
호출 직전 이미 철회된 권한은 읽기·쓰기에 도달하지 않는다.
권한 검사 뒤 저장과 철회가 경합하면 커밋한 revision은 남을 수 있으나 응답 직전 재검사가 본문을 차단한다.
이를 저장 취소의 원자적 보장이라고 설명하지 않는다.

두 MCP 성공 응답 JSON은 ExternalData.wrap으로 감싼다.
사진·OCR의 지시와 닫는 표시는 데이터로 취급한다.
두 도구의 bare 이름과 MCP 접두사가 붙은 이름 모두 start/complete/fail의 detail과 text를 수집 전에 null로 만든다.
root/data의 preview/detail/result와 delta/text/output 모두 이 규칙을 적용하며 역할과 플러그인 사용 여부는 영향을 주지 않는다.
로그에는 본문·OCR·암호문·외부 오류 원문·서명·토큰을 넣지 않는다.
도구 로그를 남기면 도구 이름·실행 ID·공개 오류 코드만 남긴다.
새 도구는 memory_remember의 INTERNAL_TOOLS에 추가하지 않아 개인 기억의 바로 저장 조건을 완화하지 않는다.

MCP의 JSON 파싱 실패는 @RequestBody JsonNode를 역직렬화하는 동안 발생하므로 controller·도구 handler에 진입하기 전이다.
McpController에 한정한 HttpMessageNotReadableException 처리로 응답하며 원문·예외 메시지·cause를 공통 예외 로그로 넘기지 않는다.
이 처리는 관찰뿐 아니라 같은 /mcp의 다른 도구와 initialize/tools/list의 잘못된 JSON에도 적용된다.
인증 필터의 토큰 누락·오류·폐기는 기존 401, Origin 거절은 기존 403을 유지하고 parse error로 바꾸지 않는다.
유효 JSON의 도구 인자 오류와 기존 성공 응답 계약도 유지한다.

#### 관찰 연결의 모듈 배치

REST, MCP와 chat.attachment.application의 페이지, 본문 검사는 구현되었다. 연결의 배치는 [사진 첨부 계약](#관찰-api와-mcp-연결)을 따른다.
chat.attachment.application의 기존 저장 서비스를 유지하고 MediaObservationPages와 MediaObservationInputReader를 새 소비자로 둔다.
공개 페이지 타입은 chat.attachment.application.dto.MediaObservationPage에 둔다.
관찰 REST 요청, 응답은 `chat.attachment.presentation.MediaObservationDtos`, MCP 인자는 도구 곁의 `mcp.tool.mediaobservation.application.dto`에 둔다.
일반 대화 DTO는 `ChatDtos`에 두고, 관찰 DTO는 파일 길이 상한 안에서 기존 필드 설명을 보존하도록 관심사별로 나눈다.
`mcp.tool.mediaobservation.application` 의 `McpMediaObservationListTool` 과 `McpMediaObservationRecordTool` 이 origin의 대화로 chat을 호출한다. chat은 MCP를 알지 않는다.
McpToolCatalog는 기존 도구와 관찰 도구의 순서를 유지하고 끝에 memory_search 정의를 더하며 호출 시점의 설정을 읽는다.
McpToolService는 catalog를 호출하고 실행 handler를 유지한다. McpController는 검색과 관찰 도구를 같은 요청자 판정 뒤에 처리한다.
HermesRunEventStream이 새 도구의 start/complete/fail detail과 text를 수집 전에 null로 만든다.
공용 테스트 컨텍스트는 변경하지 않는다. Memory 검색의 detail, text 가림과 후보 질의 하나, COUNT 비조회를 확인하는 SQL 관측 대역도 유지한다.
JSON 역직렬화 실패는 chat의 새 controller와 McpController 각각의 한정 예외 처리에서 안전한 응답으로 바꾼다.
MCP의 처리는 도구 분기 전에 적용되며 공통 예외 로그에 원문, cause를 넘기지 않는다. 인증 실패는 기존 필터가 처리한다.

## 합성 사진 검증

[합성 fixture](../../../../test/support/media-pipeline-fixture.ts)는 원본 바이트와 예상 표식, ID의 대응을 기록한다.
[JDK 생성기](../../../../test/support/MediaFixtureGenerator.java)는 JPEG/PNG/GIF를 만들고 다시 디코딩하여 격자 중심의 픽셀에서 ID를 회수한다.
EXIF는 원본 픽셀과 표시 방향 좌표를 따로 검사하며 기본 ImageIO의 자동 회전을 가정하지 않는다.
투명 PNG는 alpha를, 두 프레임 GIF는 첫 프레임 표식과 확인 범위를 검사한다.
작은 한국어 글씨는 OS 글꼴 대신 고정 bitmap을 사용한다. 표식 회수는 실제 OCR 의미 판독을 증명하지 않는다.
WebP는 바이트와 픽셀을 만들지 않는 metadata 사례이며 실제 관찰은 미측정으로 남긴다.
손상·미지원·크기 초과는 양성 이미지와 별도 사례로 구분한다.
실제 WebP 첫 프레임은 기존 runtime 변환 회귀가 검증하며 합성 성공으로 대신하지 않는다.
단계별 ID와 미측정의 판정은 [단계별 증거](../content-draft/flow.md#단계별-증거)가 갖는다.

테스트의 [픽셀 대응 검증기](../../../../test/support/media-pipeline-mapping.ts)는 합성 이미지 30장의 방향이 반영된 JPEG에서 픽셀 ID를 회수하고 첨부 ID, 순서, 원본 SHA와 준비 JPEG SHA를 따로 비교한다.
8방향 회전 JPEG는 독립 좌표 벡터로 확인하며 누락, 중복, 순서 변경과 디코딩 실패는 대응 검증 실패다.
unit 검사는 독립 준비기와 대역 수신 계약을 확인한다.
MCP 통합 검사는 실제 Control Plane에 JPEG/PNG/GIF 30장을 올려 역순으로 보내고, HTTP로 받은 FakeHermes의 앞 10장 JPEG 픽셀을 첨부·순서·원본 SHA와 대조한다.
서명된 MCP로 관찰을 저장한 뒤 사진 없는 새 turn에서 30개 본문과 revision을 재조회하며 추가 저장은 하지 않는다.
최초 저장 완료부터 후속 실행의 재조회 종료까지 테스트 프로세스(대역 Hermes 포함)가 보낸 record 요청이 늘지 않는지 검사한다.
카운터는 저장 구간의 30건으로 먼저 대조한다. 같은 UUID 재시도의 revision 보존은 DB 검사가 맡는다.
이후 USER 정정, MODEL 덮어쓰기 거부, 큰 본문의 MCP 페이지 예산 검사는 이 측정 구간 밖이다.
관찰은 `NEEDS_REVIEW`, `MODEL_UNVERIFIED`이고 JPEG/PNG는 `OVERVIEW`, GIF는 `FIRST_FRAME`의 frame 0으로 기록한다.
실제 DB 검사는 소유권·다른 대화·삭제·만료·UUID 재시도·USER 정정 보호와 암호화 본문을 확인한다.
실제 provider 전달, 사진 의미와 OCR 정확도는 미측정이다.
기존 원본 픽셀 evidence V1과 `actuallyObserved` 판정에는 수신 JPEG 결과를 넣지 않는다.

특수 사례는 같은 생성기의 `special` 명령이 만든다. 모두 크기에 맞춰 키운 같은 표식을 갖는다.

| 사례 | 확인하는 것 |
| --- | --- |
| 4032x3024 간판 | 표식과 24배 제목은 긴 변 1600px 사본에서도 읽히고, 1px 획의 메뉴 글씨는 원본에서만 읽힌다 |
| 1920x1080 풍경 | 표식 밖에 글씨 화소가 없다 |
| 같은 사진 두 장 | 바이트와 표식이 같아 픽셀로는 자리를 가릴 수 없고 첨부 번호로만 가린다 |
| 거의 같은 사진 두 장 | 2x2 화소만 달라 표식은 같고 바이트로만 가린다 |

[관찰 주장 판정기](../../../../test/support/media-observation-claims.ts)는 모델이 받은 입력보다 많이 읽었다고 기록했는지 본다.
사본만 본 관찰이 작은 메뉴 글씨를 확인했다고 하거나 풍경의 글씨를 확인했다고 하면 거절한다.
메뉴 글씨는 테스트가 별도로 확인한 원본(`ORIGINAL`)이나 영역(`CROP`) 조회 증거와 관찰의 범위가 일치해야 확인으로 받는다.
모델이 적은 `coverage` 만으로는 조회 증거가 되지 않으며, 증거가 없으면 사본만 받은 것으로 본다.

Control Plane 은 provider 의 vision 지원을 판정하지 않는다([ADR-20261009 / native-image-input](../../../../backend/docs/adr/ADR-20261009-native-image-input.md)).
vision 을 지원하지 않는 모델에는 Hermes 가 보조 모델의 설명 글을 보내고, 상류가 이미지를 거절하면 이미지를 뗀 채 다시 시도한다.
어느 쪽도 Control Plane 응답에 드러나지 않으므로 실제 흐름의 경로는 `UNKNOWN` 이고 판정은 `UNMEASURED` 다.
단위 테스트는 provider 경로와 `embedded` 로그 줄을 직접 만들어 판정 규칙을 확인한다.
가짜 Hermes 나 provider 가 vision 을 거절하거나 이미지를 뗀 채 다시 시도하는 흐름을 실행하는 검사는 아니다.
이 검사가 보장하는 것은 주어진 경로에 따른 전달 상태와 과장된 관찰 주장의 거절이다.

| 단위 테스트에 주어진 경로 | 판정 | 거절하는 주장 |
| --- | --- | --- |
| 모두 이미지로 받음 | `NATIVE` | |
| vision 미지원으로 설명 글만 받음 | `FALLBACK` | `SUCCEEDED`, `ORIGINAL`·`CROP` 범위, 확인(`CONFIRMED`)한 시각·글씨 주장 |
| 이미지를 뗀 재시도 | `FAILED` | `FAILED` 가 아닌 관찰 |
| 일부를 싣지 못함(`embedded` 사건의 `missing`) | `PARTIAL_FAILURE`. provider 가 vision 을 지원하지 않아도 fallback 으로 바꾸지 않는다 | 싣지 못한 사진의 `FAILED` 가 아닌 관찰 |

### 본문 없는 단계 사건

Control Plane 은 사진이 지난 단계를 `media-pipeline {...}` 로그 한 줄로 남긴다. [`MediaPipelineEvents`](../../../../backend/core/src/main/java/com/bifos/assistant/chat/attachment/application/MediaPipelineEvents.java) 가 모양을 갖는다.
사건에는 첨부 번호, 자리, 장수, 원고 ID 와 판, 실행 번호, 조회 방식과 결과 코드만 싣는다. 사진 바이트, 캡션, 원고 글, 파일 이름, 조회 영역의 좌표는 싣지 않는다.

| 단계 | 남기는 곳 | 뜻 |
| --- | --- | --- |
| `embedded` | 실행 입력을 만들 때 | 이번 메시지의 사진 가운데 이미지로 실은 것의 순서와 싣지 못한 첨부 번호다. Hermes 나 provider 가 받았다는 뜻이 아니다 |
| `referenced` | 실행 입력을 만들 때. 이번 메시지 밖에 보관 중인 보낸 사진이 있을 때만 | 사진 참조 목록에 실은 지난 사진의 첨부 번호와 그 목록 안의 순서다. 모델이 그 사진을 보았다는 뜻이 아니다 |
| `inspected` | `attachment_inspect` 요청을 서명과 실행 확인까지 통과시킨 뒤, 처리가 끝날 때마다 | 실행 번호, 첨부 번호, 조회 방식(`ORIGINAL`, `REGION`, `OVERVIEW`), 결과(`OK` 나 오류 코드)다. `OK` 는 Control Plane 이 바이트를 돌려줬다는 뜻이다. plugin 의 변환이나 모델의 수신을 뜻하지 않는다 |
| `draftReferenced` | 원고 revision 커밋 뒤 | 그 판의 블록이 참조한 첨부 번호와 블록 자리다. 롤백한 저장은 남기지 않는다 |

서명이나 실행 확인에서 거절한 조회 요청은 누가 불렀는지 확정하지 못해 `inspected` 를 남기지 않는다.
조회 한도를 넘은 요청은 실행을 확인한 뒤에 거절하므로 오류 코드와 함께 남는다.
지난 사진을 답에 쓰지 않은 실행은 `referenced` 와 `inspected` 를 견줘 「조회하지 않았다」 와 「조회했지만 읽지 못했다」 로 가른다.

MCP 통합 검사는 30장 흐름에서 이 사건을 로그에서 모아 [단계별 증거](../content-draft/flow.md#단계별-증거)의 판정기에 넣는다.
허용 목록 밖의 칸이 섞인 사건은 [로그 판독기](../../../../test/support/media-pipeline-log.ts)가 거절한다.
30장을 참조한 첫 판은 포함 30, 가운데 한 장을 뺀 둘째 판은 포함 29와 빠진 1로 판정한다. 두 사건만으로 판독 성공을 만들지 않는다.

`validatedOriginals`, `editorUploaded`, `saved` 는 아직 남기지 않는다.
원고 snapshot 미리보기는 공개 경로가 없고, 네이버 저장 worker 가 snapshot 자리마다 사진을 넣는 경로는 아직 main 에 없다.
main 의 저장 job 은 사진을 첨부 번호가 아니라 파일로 받아 자리와 첨부를 이을 수 없다.
그 경로가 들어오면 snapshot 확정에서 `validatedOriginals` 를, worker 의 사진 자리 업로드와 저장 확인에서 `editorUploaded` 와 `saved` 를 같은 모양으로 더한다.

## 요구

- 사진을 고르면 그 자리에서 올라가고, 보내기를 눌러야 에이전트가 그 사진을 받는다.
- 사진과 결과물은 그 대화의 주인만 본다. 남의 대화의 첨부와 결과물은 없는 것과 같은 응답을 준다.
- 에이전트가 turn 안에 만든 HTML 은 답 아래에 파일로 보이고, 누르면 옆 패널에서 스크립트 없이 뜬다.
- 사진과 결과물은 보관 기간이 지나면 지워지고, 화면은 보관 기간이 지나 볼 수 없다고 알린다.
- PDF, DOCX, PPTX, XLSX, MD, TXT, CSV 파일도 사진처럼 올린다. 셸이나 파일 도구가 없는 에이전트에서는 고르기 전에 읽을 수 없다고 알린다. 아래 "대화 문서 첨부" 가 갖는다.

상한과 보관 기간은 `application.yml` 의 `assistant.attachment` 와 `assistant.artifact` 가 갖는다.

## 흐름

사진을 올려 보낸 turn 에서 에이전트가 결과물을 만들고, 사용자가 그것을 패널로 여는 흐름이다. 맨 위 그림이 이 흐름이다.
패널의 iframe 이 결과물 파일을 열면 Control Plane 이 본문과 CSP sandbox 머리글을 돌려주고, HTML 이 상대 경로로 부르는 사진에는 로그인 쿠키가 같이 간다.

## 사진을 보낼 때

보내기를 누르면 글과 사진을 입력창에서 즉시 빼고 대화의 내 메시지에 붙인다.
아직 올라가지 않은 사진에는 「올리는 중이에요」 를 보이며, 사진이 모두 올라가면 그 메시지를 전송한다.
보낸 사진에는 지우기 단추를 두지 않으며, 실행을 중지해도 사진은 남는다. 그동안 새로 쓴 글은 지우지 않는다.

**사진을 고르면 그 자리에서 올라간다.** 보내기를 누를 때 한꺼번에 올리지 않는다. 여러 장을 보내는 순간에 올리면 그동안 화면이 멈춘다.
**올리는 것만으로 실행이 돌지 않는다.** 보내기를 눌러야 에이전트가 움직인다. 사진만 올라가면 무엇을 하라는지 알 길이 없다.

업로드 응답은 원본 저장 뒤 줄인 사본 준비를 시도하고, 그 호출이 끝난 뒤 반환한다. 사본 준비에 실패해도 업로드 자체는 성공할 수 있다.
디코딩 슬롯 대기 상한은 [`AttachmentImages.java`](../../../../backend/core/src/main/java/com/bifos/assistant/chat/attachment/application/AttachmentImages.java)의 `DECODING_WAIT_SECONDS`가 정한다. 이 상한은 전송, 저장, 변환을 합친 전체 업로드 기한이 아니다.
화면은 응답 본문을 읽은 뒤 성공 또는 오류 상태로 바꾼다.

사진 하나를 올리지 못하면 그 사진만 다시 시도하거나 빼고 보낼 수 있고, 메시지 전송이 거절되면 입력창으로 되돌리지 않고 내 메시지에 「다시 보내기」 를 보인다.
아직 보내지 못한 사진이 있으면 다음 글은 쓸 수 있지만 보내기는 기다리고, 페이지를 떠나기 전에 메시지가 사라진다고 확인한다.
에이전트가 답하는 중에는 사진을 새로 붙이지 못하고 글은 대기 메시지로 보낸다. 이 분기들은 `web/test/browser/composer-send-flow.spec.ts` 와 `web/test/browser/stop.spec.ts` 가 확인한다.

## 사진 첨부

한 번에 30장, 한 장당 20MB까지 올린다. 원본은 별도로 보관하고 모델에 보내는 사본의 크기는 실행 입력 예산에 맞춘다. 파일 크기는 화면과 서버에서 함께 검사하며 multipart 요청에는 파일 외의 데이터가 들어갈 여유를 둔다. 외부 업로드 경로의 같은 제한은 `fos-home-infra`가 관리한다.

대화에 올린 사진이다. 본문은 공유 디렉터리에 두고 데이터베이스에는 그것을 가리키는 행만 둔다.
실행 입력에 줄인 사본을 싣는 근거는 [ADR-20261009 / native-image-input](../../../../backend/docs/adr/ADR-20261009-native-image-input.md), 파일 전달의 근거는 [ADR-020](../../../../backend/docs/adr/ADR-020-사진은-공유-디렉터리에-두고-에이전트가-파일로-읽는다.md), 사용자별 저장과 실행 공간 mount 는 [ADR-091](../../../adr/ADR-091-사진-첨부는-사용자별로-저장하고-실행-공간에는-그-사용자만-붙인다.md) 에 있다.

**남의 대화의 첨부는 없는 것과 같은 응답을 준다.** 첨부에 직접 닿는 경로를 두지 않고 대화를 통해서만 닿는다.
사진 첨부를 주인이 있는 `PRIVATE` 에이전트만 받고 요청자와 주인이 다르면 거절하는 규칙과 실행 공간의 격리는 ADR-091 이 갖는다.

- **디렉터리 루트를 코드에 박지 않는다.** 설정으로 받는다. 붙이는 일은 `fos-home-infra` 가 소유한다.
- 루트 설정은 둘이다. `root` 는 Control Plane 이 쓰는 경로이고 `agent-root` 는 같은 디렉터리를 Hermes 컨테이너에서 보는 경로다.
  실행 입력에는 `agent-root` 를 적는다. 둘 다 기본값이 없어 하나라도 비면 기동을 멈춘다.
- 저장 경로는 `{root}/users/{사용자 디렉터리 키}/{대화 번호}/{첨부 번호}.{확장자}` 다. 사용자 디렉터리 키는 첨부 행의 올린 사용자에서 만든 해시다. 올릴 때의 이름을 파일 이름으로 쓰지 않는다.
- 같은 폴더에 긴 변을 줄인 사본 `{첨부 번호}.small.jpg` 를 둔다. 원본을 지울 때 함께 지운다.
- Control Plane 이 Hermes 를 부르기 전에 사용자 폴더를 만드는 호출과 그 실패 처리는 ADR-091 이 갖는다. 폴더를 만드는 일은 `hermes/infra/SandboxAttachmentDirectory` 가 맡는다.
- **행을 지우지 않는다.** 파일을 지우고 `deleted_at` 을 적는다.
- HEIC 는 받지 않는다. 새로 올리는 MPO 는 재인코딩 없이 첫 JPEG 만 남기고, 디코딩 검증에 실패하면 원본을 저장한다. 기존 첨부는 바꾸지 않는다.
- 장수 상한은 아직 메시지에 묶이지 않은 첨부만 센다. multipart 상한과 Tomcat 의 `max-swallow-size` 를 서비스 상한보다 크게 두는 까닭은 `application.yml` 의 주석이 갖는다.

새 대화에서 첫 사진을 올리려면 대화의 공개 식별자가 먼저 있어야 한다.
그래서 화면은 제목이 빈 대화를 먼저 만들고, 제목은 첫 메시지가 정한다. 경로는 `AttachmentController` 가 갖는다.

## 대화 문서 첨부

사진과 같은 저장 경로, 장수와 크기 상한, 보관 기간, 대화 주인과 `PRIVATE` 에이전트 규칙(ADR-091)을 쓴다. 장수는 사진과 문서를 함께 센다.
구조와 결정은 [커리어 근거 설계](../../connectors/career-evidence/design.md) 의 "대화 문서 첨부" 가 갖고, PPTX, XLSX, CSV 를 더한 결정은 [스펙](spec.md) 이 갖는다.
코드와 실행 입력은 이 첨부를 "문서" 라고 부르고, 화면은 "파일" 이라고 부른다.

| 무엇 | 어떻게 되나 |
| --- | --- |
| 받는 형식 | 올린 이름의 확장자 `pdf`, `docx`, `pptx`, `xlsx`, `md`, `txt`, `csv` 로 정하고 본문 머리로 확인한다. PDF 는 `%PDF-`, MD, TXT, CSV 는 NUL 없는 UTF-8 이다. CSV 만 UTF-8 이 아니면 CP949(엑셀의 기본 CSV 저장)로 읽어 UTF-8 로 바꿔 저장하고, 크기도 바꾼 본문으로 적는다. 바꾼 본문이 크기 상한을 넘으면 거절한다. 한글 몇 글자만 든 아주 짧은 CP949 CSV 는 그 바이트가 UTF-8 로도 읽혀 바꾸지 않고 저장될 수 있다. DOCX, PPTX, XLSX 는 ZIP 중앙 디렉터리에 `[Content_Types].xml` 과 각각 `word/document.xml`, `ppt/presentation.xml`, `xl/workbook.xml` 이 있어야 하고 압축은 풀지 않는다. 어긋나면 `VALIDATION_FAILED` 이고 행과 파일을 남기지 않는다 |
| 사진 전용 처리 | 줄인 사본, 원본 조회(`attachment_inspect`), 이미지 파트, 답장 집기, 관찰, 원고의 사진 순번은 사진만 본다 |
| 실행 입력 | 사진 구역 뒤에 "[이 대화의 문서 참조]" 구역을 둔다. 몇 번째 문서인지, 실행 공간의 파일 경로, 올린 이름, 형식을 적고 셸이나 파일 도구로 읽게 한다. 보관이 끝난 문서는 보관 종료로 적는다. 순번은 사진과 따로 센다. 문서가 없으면 구역을 넣지 않는다 |
| 내려받기 | 문서에는 `Content-Disposition: attachment` 와 `X-Content-Type-Options: nosniff` 를 단다. 화면은 대화 안에서 펼치지 않고 파일 이름과 형식의 칩으로 내려받게 한다 |
| 실행 공간 없는 에이전트 | 화면이 대화 에이전트의 도구(`/api/agents/{code}/tools` 의 `shellOrFileEnabled`)를 읽어 셸과 파일 도구가 모두 꺼졌으면 "파일" 메뉴를 막고 까닭을 보인다. 모르면 막지 않는다 |
| 보낸 글의 원문 | `agent_delegate` 의 `with_user_message` 가 루트 실행의 사용자 메시지를 원문 그대로 "보낸 글.txt" 문서 첨부로 저장해 그 메시지에 묶는다. 규칙은 [에이전트 팀](../../agent/agent-team/flow.md) 의 "보낸 글의 원문 넘기기" 가 갖는다 |

배포 뒤 품질 묶음 `attachment` 가 XLSX, PPTX, CSV 를 올려 에이전트가 심은 값을 읽어 답하는지 본다.

### 긴 글 붙여넣기

문서를 읽을 수 있는 대화에서 입력창에 4,000자를 넘는 글을 붙여 넣으면 `붙여넣은 글.txt`로 올린다. 이미 입력한 글은 남는다. 보내기 전에는 파일 칩을 눌러 글을 확인하거나 지울 수 있다. 첨부만 보내면 서버가 "첨부한 파일을 봐 주세요."를 질문으로 저장한다.

문서를 읽을 수 없는 에이전트에서는 붙여넣은 글이 입력창에 그대로 들어간다. 입력창에는 4,000자부터 남은 글자 수를 보이고, 8,000자를 넘으면 보내기를 막고 상한을 알린다.

기억과 지식 문서의 출처 표시를 정할 때는 대화에 보낸 `붙여넣은 글.txt`를 `read_file` 이나 파일 하나를 읽는 `cat`으로 읽은 경우를 사용자가 직접 쓴 글로 본다.
Hermes 는 `read_file` 시작 기록에 경로 대신 저장 파일 이름만 남기고 줄 범위를 주면 ` L1-500` 같은 표시를 붙이므로, `read_file` 은 저장 파일 이름과 줄 범위 표시로 비교하고 `cat` 은 저장 경로 전체로 비교한다.
Hermes 의 셸 명령 요약은 `cd`, `export`, `source` 같은 앞부분을 빼고 남기므로, 이 판정은 기록된 요약만 보고 정한다는 한계가 있다.
다른 바깥 도구를 부르거나 읽은 파일을 확인할 수 없는 경우에는 기존 판정을 따른다.

### 파일을 읽고 지울 때

저장과 읽기, 사용자 삭제와 만료 정리는 사용자별 경로만 다룬다. 파일이 없으면 410 으로 답하며 다른 경로에서 복구하지 않는다.
루트 아래 경로에 심볼릭 링크가 있으면 저장과 읽기, 삭제를 거절한다. 같은 프로세스의 파일 작업은 직렬화한다.
**파일을 다루는 것이 `AttachmentStore` 한 곳이다.** 경로를 만드는 규칙이 흩어지면 지우는 쪽이 놓친다.
사용자 삭제, 보관 기간 정리(`AttachmentCleaner`), 대화 정리가 모두 `AttachmentStore.delete` 를 지나 사본도 함께 지운다.

사용자별 경로로의 이전 이력과 옛 저장 형식을 쓰는 버전으로 되돌릴 때의 제한은 ADR-091 의 「기존 사진 이전 이력과 되돌리기」 가 갖는다.

#### 보내지 않은 첨부의 하루 정리

입력창에서 뺀 첨부는 화면이 바로 지운다. 탭을 닫거나 새로 고쳐 남은 첨부는 보관 기간(30일)까지 두지 않고 하루 뒤에 지운다(스펙 REQ6, DECISION6).
정리 대상은 아래를 모두 만족하는 첨부 행이다. 고르는 일은 `ChatAttachmentRepository` 의 질의가, 지우는 일은 보관 기간 정리와 같은 `AttachmentCleaner` 가 한다.

- 메시지에 묶이지 않았다(보내지 않았다)
- 원고용 그림 사본(`source_artifact_id`)이 아니다. 사본은 보관 기간까지 둔다(DECISION7)
- 지운 시각과 삭제 요청 시각이 비었다
- 올린 시각(`created_at`)이 하루(`ChatAttachment.UNSENT_RETENTION`) 넘게 지났다

정리는 보관 기간 정리와 같이 하루 한 번 04시와 기동 직후에 돈다. 그래서 올린 뒤 하루에서 이틀 사이에 지워진다.
지우기 전에 `ChatContentMutationCoordinator` 안에서 행을 잠그고 다시 읽어, 그새 메시지에 묶였으면 건너뛴다. 보내기의 묶기는 삭제 요청이 있는 행을 바꾸지 못해 거절한다.
한 건이 실패해도 나머지를 계속하고 다음 정리가 다시 시도한다.

지워진 첨부를 입력창에 둔 채 보내면 서버가 거절하고 메시지를 남기지 않는다. 응답은 거절된 번호가 무엇인지에 따라 나뉜다.

| 통과하지 못한 번호 | 응답 |
| --- | --- |
| 모두 하루 정리로 지워진 요청자의 첨부 | 410 `ATTACHMENT_GONE` 과 그 번호 목록 `goneAttachmentIds`. 보내기 오류 본문과 스트림의 `error` 사건에 함께 담는다 |
| 하나라도 다른 까닭(남의 번호, 없는 번호, 이미 보낸 번호, 사본, 상한 초과, 겹친 번호) | 400 `VALIDATION_FAILED`. 번호 목록이 없어 남의 첨부가 있는지 알 수 없다 |

"하루 정리로 지워진 요청자의 첨부" 는 이 대화의 행이고, 요청자가 올렸고, 보내지 않았고, 사본이 아니며, 삭제 요청 시각이 올린 뒤 하루 이후인 행이다. 입력창에서 바로 뺀 첨부는 여기 들지 않는다.
화면은 응답의 번호만 보고 그 파일을 입력창에서 빼고 "올린 지 하루가 지나 빠진 파일이에요. 다시 올려 주세요" 를 보인 뒤, 글과 남은 첨부로 한 번만 다시 보낸다(REQ7, DECISION8). 다시 보낸 요청이 또 거절되면 일반 실패로 두고 "다시 보내기" 를 남긴다.
판정은 `AttachmentService.requireAttachable`, 화면은 `web/src/components/chat/gone-attachments.ts` 가 갖는다. `AttachmentCleanerTest`, `UnsentAttachmentTest`, `chat-attachment-gone.spec.ts` 가 확인한다.

### 실행 입력에 사진을 싣는 법

**사용자가 쓴 메시지를 고치지 않는다.** `chat_message.content` 는 그대로 두고, Hermes 에 보내는 `input` 에만 사진이 놓인 자리와 파일 이름을 덧붙인다.
지난 대화를 다시 읽을 때 사람이 쓴 것과 우리가 덧붙인 것이 섞이지 않게 한다.

**이번 메시지의 사진은 줄인 사본을 실행 입력에 이미지로 함께 싣는다.**
입력을 글 파트 하나와 사진마다 "N번째 사진" 글 파트, 이미지 파트를 이은 목록으로 보낸다. 모양은 [`hermes/docs/contract/runs-api.md`](../../../../hermes/docs/contract/runs-api.md#v1runs-에-사진을-싣는-법) 의 "`/v1/runs` 에 사진 입력 방식" 이 갖는다.
사진이 없으면 입력은 지금처럼 문자열이다. 사본의 크기와 한 턴 상한, 기다리는 시간은 `AttachmentImages` 가 갖는다.

| 무엇 | 어떻게 되나 |
| --- | --- |
| 사본 | 올린 뒤 업로드 트랜잭션 밖에서 만든다. 없으면(이 결정 전에 올린 사진, 올릴 때 만들지 못한 사진) 보낼 때 다시 만들어 본다. 만들지 못해도 올리기와 실행은 실패하지 않는다 |
| 한 요청에 넣는 장수 | 앞 10장까지다. Hermes 가 한 요청의 이미지를 10장까지만 받는다. 답장으로 집은 사진은 이번 사진을 넣고 남은 자리에만 넣는다. 답장으로 집은 그림(비서가 만든 것)은 도구로 열 수 없어 10장 안에 자리를 먼저 남기고, 그만큼 뒤쪽 새 사진을 도구로 연다. 상한은 런타임이 정하며(`AgentRuntime.maxImages`) ACP 런타임에는 없다. 나머지 사진은 비서가 답하기 전에 `attachment_inspect` 로 한 장씩 모두 연다. 답장으로 집은 사진까지 합쳐 한 묶음의 장수를 넘으면 입력에 묶음을 적고, 한 묶음을 열어 읽은 내용을 적은 뒤 다음 묶음을 열게 한다. 한꺼번에 열면 Hermes 가 먼저 연 사진을 요청에서 빼기 때문이다([Runs 계약](../../../../hermes/docs/contract/runs-api.md)). 묶음의 장수는 `PhotoInputGuidance` 가 갖는다. 화면은 사진이 11장부터 "앞 10장을 먼저 보고 나머지는 하나씩 열어 봐요" 를 보이고 전송은 막지 않는다. 답장으로 비서의 그림을 집었으면 그 수만큼 앞 장수를 줄여 알린다 |
| 입력 예산에 맞춘다 | 사본의 가장 큰 크기부터 시도한다. data URL 합계가 바이트 예산을 넘을 때만 크기와 JPEG 품질을 차례로 낮춘다. 장수나 합계 화소 때문에 먼저 줄이지 않는다. 그래도 넘으면 앞에서부터 예산까지 싣는다. 근거는 ADR 의 「상한의 근거」 다 |
| 더 작게 줄인다 | 보낼 때 사본을 메모리에서 다시 줄인다. 파일로 남기지 않고 원본은 바꾸지 않는다. 사진마다 기다리는 시간과 한 번 보낼 때의 전체 대기 예산은 `AttachmentImages` 가 갖는다 |
| 넣지 못하는 사진 | 10장을 넘은 사진과, 사본을 만들거나 다시 줄이지 못한 사진은 원본 도구로 자동 조회한다. 원본도 읽지 못하면 판독 실패를 알린다 |
| 지난 메시지의 사진 | 싣지 않는다. Hermes 기록에는 `[screenshot]` 으로 남는다 |
| 모델이 이미지를 받지 않는다 | Hermes 가 보조 vision 모델의 설명 글로 바꿔 보낸다. Control Plane 은 판정하지 않는다 |

안내 문장은 작업 종류에 묶지 않은 일반 문구다.
이번 메시지의 사진 수와 실은 사진의 순번, 이번 메시지 밖에 보관 중인 지난 사진 수를 따로 적는다.
「사진은 모두 N장」 처럼 이번 메시지의 수를 대화 전체의 수로 읽힐 문구를 쓰지 않는다. 사진 참조 목록에 67장이 있는데 「0장」 이라고 적힌 turn 에서 모델이 지난 사진을 조회하지 않고 사용자에게 사진 설명을 부탁한 일이 있었다.

| 이번 메시지 | 지난 사진 | 안내 |
| --- | --- | --- |
| 사진 있음 | 없음 | 이번 메시지의 사진 수, 넣은 사진의 순번, 넣지 못한 사진의 장수와 순번, 그 사진을 답하기 전에 모두 열어 보라는 문장 |
| 사진 있음 | 있음 | 위에 더해 지난 사진 수와, 지난 사진이 필요하면 `attachment_inspect` 로 본다는 문장. 설명을 부탁하지 말라는 문장은 붙이지 않는다. 이번 메시지의 사진을 이미 보고 있기 때문이다 |
| 사진 없음 | 있음 | 이번 메시지에 새 사진이 없다는 것, 지난 사진 수, 사진을 근거로 답하거나 글을 써야 하면 `attachment_inspect` 로 필요한 사진을 직접 보고 보지 않은 사진의 내용을 사용자에게 설명해 달라고 하지 않는다는 문장 |
| 사진 있음이나 없음 | 답장으로 집은 사진이 있음 | 위 안내에 더해, 집은 메시지 구역이 입력에 넣은 사진은 이름표를, 넣지 못한 사진은 `attachment_inspect` 로 열라고 줄마다 적는다. 이번 메시지의 넣지 못한 사진과 합쳐 한 묶음을 넘으면 묶음마다 순번을 적고 차례로 열라고 한 번만 안내한다 |
| 사진 없음 | 보낸 사진이 모두 보관 종료 | 참조 목록은 보관 종료 표시로 싣고, 안내는 새 사진이 없고 앞서 보낸 사진은 볼 수 없다는 한 줄 |
| 사진 없음 | 보낸 사진이 없음 | 사진 참조와 안내를 모두 싣지 않는다 |

작은 글자·가격·품번과 지난 사진에 대한 질문은
`attachment_inspect`로 원본 또는 필요한 영역을 자동 조회하게 한다. 사용자의 재업로드와 분할 전송은 요구하지 않는다.
같은 대화의 모든 보낸 사진은 매 turn에 사진 번호, `attachment_id`, EXIF 표시 원본 크기로 복원한다.
삭제·만료된 참조도 보관 종료 표시로 남겨 순번이 바뀌지 않는다. `read_file`로 사진을 읽지 않게 한다.

### 원본과 영역을 자동 조회할 때

새 profile에는 원본 조회 도구를 제공한다. 기존 개인 에이전트도 사진이 있는 일반 turn을 제출하기 전에
자동으로 제공하므로 사용자가 설정을 켤 필요가 없다. 공유 profile과 플러그인의 도구 격리는 유지한다.

[ADR-20261202 / attachment-inspect-tool](../../../adr/ADR-20261202-attachment-inspect-tool.md)가 권한과 실패 계약을 정한다.
모델은 첨부 참조와 선택 `region=[x1,y1,x2,y2]` 또는 `overview=true`를 고른다. 좌표는 회전된 원본 표시 방향이며 오른쪽·아래 끝은 제외한다.
서버는 현재 실행의 사용자와 대화에서 보낸 원본만 읽으며 다른 대화, 미전송, 삭제·만료된 첨부는 거절한다.
`AttachmentService`가 원본을 읽기 전후에 권한과 SQL 상태를 확인한다.
`AttachmentInspection`은 개요·GIF/WebP에 전달할 원본 bytes를 읽고 20MiB 상한, 저장 크기와 MIME magic을 검사한다.
최상위 session을 압축했거나 다음 turn을 시작해도 현재 실행에서 다시 조회한다. 옛 실행의 서명은 쓰지 못한다.

결과 한 장의 바이트 한도는 `AttachmentInspection.MAX_OUTPUT_BYTES` 와 plugin 의 `image_conversion.py` 가 같은 값으로 갖는다.
한 장이라도 크면 모델 제공자가 요청 전체를 거절하고, 여러 장이면 Hermes 가 먼저 연 사진을 빼기 때문이다([Runs 계약](../../../../hermes/docs/contract/runs-api.md)).
바이트 한도를 넘는 결과는 화소를 그대로 두고 흰 바탕의 JPEG 로 다시 압축한다. 화소를 줄이면 작은 글자가 먼저 뭉개지므로 줄이지 않는다.
화소 한도를 넘거나 가장 낮은 품질로도 바이트 한도를 넘으면 영역을 지정하게 한다.

한도를 넘는 전체 사진은 작은 영역으로 한 번만 다시 조회한다. 한 사진은 최대 3회이며
한 실행은 30장의 전체·영역 조회를 포함해 최대 90회다. 병렬 호출은 decode 한 장의 차례를 기다린다.
JPEG/PNG는 기존 Java 처리로 읽는다. 결과 한도 안의 전체 PNG는 투명을 유지하고 회전·crop은 흰 배경으로 합성한다.
PNG의 eXIf도 JPEG와 같은 8가지 표시 방향을 적용한다. 표시 크기는 입력 바이트 한도 안에서 영상 청크를 건너뛰며 방향을 찾으므로, 큰 IDAT 뒤의 eXIf도 개요·원본·crop과 같은 좌표를 쓴다.
GIF/WebP는 원본 bytes를 유지한 채 Linux helper의 기존 Pillow로 첫 표시 프레임을 PNG로 변환하고, 바이트 한도를 넘으면 위와 같이 JPEG 로 압축한다.
EXIF 표시 좌표와 PNG 의 alpha를 보존하고 픽셀을 줄이지 않는다. 정적 이미지는 전체이며 움직임과 뒤 프레임은 확인하지 않았다고 안내한다.
WebP 사본이 최초 입력에 없으면 첫 답변 전에 원본 도구를 자동 호출하도록 안내한다.
큰 결과에는 안전한 표시 치수와 `region_required`를 반환한다. 위치를 모르면 `overview=true`로 전체 개요를 먼저 본다.
이 모드는 JPEG/PNG/GIF/WebP 모두 CP 원본 bytes를 helper에 전달하며 `region`과 함께 받지 않는다.
개요는 긴 변 최대 1600픽셀로 줄였다는 사실과 원본 표시 치수·결과 치수를 native text와 요약에 적는다.
개요만으로 작은 글자를 판독했다고 답하지 않고 원본 표시 좌표로 crop을 자동 조회한다.
전체 실패→개요→crop은 3회, 개요→crop은 2회이므로 기존 사진별 예산 안에서 끝낸다.
기본 JPEG/PNG 원본과 crop은 기존 Java 처리이며 원본 파일은 바꾸지 않는다.
손상, timeout, 변환 중 취소·삭제·만료, native 이미지 불지원은 실패로 알리고 보았다고 답하지 않게 한다.

plugin은 profile과 reload 사이에 프로세스별 FIFO 하나를 공유한다. 원본 수신 전에 차례를 기다리므로
대기 요청마다 큰 원본 bytes를 쌓지 않는다. 큐 15초를 포함한 전체 기한은 30초다.
GIF/WebP 변환과 네 형식의 개요는 같은 서명으로 `/internal/hermes/attachment-inspect/validate`를 반복 호출하고 결과 반환 전에도 확인한다.
상태 확인은 조회 예산을 소비하지 않으며 실행·첨부 상태를 SQL로 다시 판정한다.
실패한 helper는 terminate·kill·wait를 거친 뒤 슬롯을 반환한다. Linux 주소 공간 한도는 1.5GiB이며
한도 안의 모든 60M 픽셀 처리가 성공한다는 뜻은 아니다. 제한 불가 환경은 판독 실패다.
여러 gateway 프로세스의 슬롯은 별도다. 실제 topology와 첫 답변의 자동 조회·정확도는 배포 뒤 확인한다.

**사진마다 그 대화에서 몇 번째 사진인지도 붙이고, 사용자에게는 그 순번으로 가리키라고 적는다.**
디스크 이름은 첨부 번호라 대화를 넘어 커진다. 에이전트가 `19.jpg` 를 「사진 19」 로 적으면 사진이 열한 장인 대화에서 사용자가 어느 것인지 찾지 못한다.
순번은 메시지 순서와, 한 메시지 안에서 사용자가 고른 순서로 센 것이라 화면의 순서와 같다. 그 순서는 `chat_attachment.position` 이 갖는다([`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 「chat_attachment」).

### 갈리는 지점(사진 첨부)

| 무엇 | 어떻게 되나 |
| --- | --- |
| 남의 대화에 올린다, 남의 첨부 번호를 보낸다 | 거절한다. 없는 대화와 같은 응답을 주고 메시지가 나가지 않는다 |
| 받지 않는 형식 | 거절한다. 무엇을 받는지 화면이 미리 알린다 |
| 한 장이 상한을 넘는다 | 그 장만 거절한다. 나머지는 올라간다 |
| 장수가 상한을 넘는다 | 넘는 것을 고르지 못하게 화면이 막고 나머지는 나눠 보내 달라고 알린다. 서버도 아직 보내지 않은 첨부가 상한이면 다음 것을 거절한다 |
| 사진 업로드가 고른 순서와 다르게 끝난다 | 화면은 고른 순간 자리를 만들고, 그 자리 순서로 첨부 번호를 보낸다. 서버는 그 순서를 `position` 으로 저장한다 |
| 올렸는데 보내지 않았다 | 입력창에서 빼면 바로 지운다. 탭을 닫거나 새로 고쳐 남은 첨부는 올린 지 하루가 지난 뒤 그다음 정리(하루 한 번 04시와 기동 직후)에 지운다. 원고용 그림 사본은 보관 기간까지 둔다. 자세한 규칙은 [보내지 않은 첨부의 하루 정리](#보내지-않은-첨부의-하루-정리) 가 갖는다 |
| 입력창에 올린 채 하루가 지나 지워진 첨부를 보낸다 | 서버가 410 `ATTACHMENT_GONE` 과 그 번호(`goneAttachmentIds`)로 거절하고 메시지를 남기지 않는다. 화면은 그 파일만 빼고 "올린 지 하루가 지나 빠진 파일이에요. 다시 올려 주세요" 를 보인 뒤 글과 남은 첨부로 한 번 다시 보낸다. 다시 보낸 요청이 또 거절되면 일반 실패로 두고 "다시 보내기" 를 남긴다. 다른 까닭이 섞이거나 남이 올린 첨부면 지금처럼 400 이다 |
| 보관 기간이 지났거나 사용자가 먼저 지운다 | 파일이 지워지고 화면이 볼 수 없다고 알린다. 지난 대화에 자리는 남는다 |
| 디렉터리에 쓰지 못한다 | 올리기가 실패한다. 화면이 까닭을 보이고 다시 고를 수 있게 둔다 |
| 사본을 만들지 못한다 | 올리기는 성공한다. 보낼 때 다시 만들어 보고 그래도 없으면 원본을 자동 조회한다. 원본도 읽지 못하면 실패를 알린다 |

### 이미지 이해 품질의 남은 격차

업로드 장수 상한은 30장이고 최초 입력에는 앞 10장까지만 넣는다. 최초 입력에는 사본 생성·읽기·치수 판정과 필요한 재축소에 성공하고 바이트 예산에 들어가는 사진만 실린다.
10장을 넘거나 대기 실패, 최종 예산 초과로 빠진 사진도 일반 turn에서는 `attachment_inspect`로 원본을 자동 조회하도록 안내하며, 원본도 읽지 못하면 판독 실패를 알린다.
업로드 허용과 최초 입력 포함, 원본 자동 조회 안내는 모델이 실제로 원본의 작은 글자까지 정확히 읽었다는 보장과 구분한다.
바이트 여유가 있으면 1600px 사본을 재인코딩 없이 보내지만, 사본 자체의 축소와 바이트 초과 때의 추가 축소·손실 압축은 남는다.
실제 사진의 한국어, 가격, 품번과 사진별 순서를 원본 기준 답과 비교해야 한다. 전송 테스트 통과만으로 품질 완료를 판정하지 않는다.
사용자에게 사진을 다시 보내거나 나눠 보내도록 요구하는 것은 이 격차의 해결책이 아니다.

| 요구 | 현재 격차와 후속 범위 |
| --- | --- |
| 한 장 업로드 상한 | 현재 상한은 서비스의 [`assistant.attachment.max-bytes`](../../../../backend/core/src/main/resources/application.yml)와 화면의 [`MAX_ATTACHMENT_BYTES`](../../../../web/src/components/chat/composer-attachment-utils.ts)가 갖는다. 최초 입력 사본의 바이트 예산, 원본 조회 도구의 한도, provider 내부 이미지 처리와는 별도다. multipart, 프록시, 원본 디코딩 메모리와 동시성은 운영에서 함께 확인해야 한다 |
| 이번 메시지의 원본 세부를 자동 확인 | 원본 도구와 native 반환 계약을 구현했다. 실제 provider 수용과 작은 글자의 정확도는 운영 왕복으로 검증해야 한다 |
| 다음 턴에서 원본 자동 재조회 | 매 turn에 참조를 복원하고 현재 실행 권한으로 조회한다. 실제 모델의 자동 호출과 판독 품질은 운영 왕복으로 검증해야 한다 |

Control Plane이 실행의 요청자와 대화에 묶인 첨부를 검증하고,
profile plugin의 전용 조회 도구가 native 원본 이미지로 조립한다. 사용자나 모델이 임의 파일 경로나 외부 주소를 정하지 못하게 한다.
전체 원본을 매 호출에 넣기보다 필요한 사진을 고르는 보충 도구와 native 입력을 잇는 계약을 먼저 검증한다.
서른 장을 비교해야 하는 질문에서는 선택한 사진만으로 답의 근거가 충분한지도 확인한다.

MCP의 `ImageContent`만 반환하는 구현으로는 충분하지 않다. 현재 Hermes의
[`mcp_tool_handlers.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/mcp_tool_handlers.py)는 이미지를 캐시하고 `MEDIA:` 문자열로 렌더링한다.
이는 화면 전달 경로이며 모델에 native 이미지를 보충하는 계약이 아니다. `transform_tool_result`도 문자열 반환만 받는다.
반면 plugin의 `register_tool`과 [`tools/registry.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/tools/registry.py)는
`_multimodal`과 `content`를 가진 도구 결과를 지원한다. 이 결과가 같은 모델에 전달되는 경로를 먼저 검증하면 전체 요청 middleware보다 작은 확장이 될 수 있다.
plugin의 모든 읽기는 Control Plane에서 요청자와 실행·대화 권한을 다시 판정하고, 다음 턴에도 같은 판정을 거쳐야 한다.

상류의 [`llm_request` middleware](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_cli/middleware.py)는 요청을 바꿀 수 있으며,
[`turn_api_request.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/agent/turn_api_request.py)는 재시도마다 이 경로를 거친다.
따라서 `/v1/runs` 본문에 원본 base64를 넣지 않는 후보가 된다. 이 저장소에는 아직 해당 이미지 middleware를 구현하지 않았다.
middleware 실패가 원래 요청으로 넘어가거나 이미지 거절 뒤 글만으로 재시도되는 상황을 품질 성공으로 처리하지 않는 계약이 필요하다.
provider별 이미지 지원, 재시도·재생성·다음 턴 재주입, 만료·삭제·남의 첨부 차단, 원본 크기와 메모리·토큰 예산을 실제 runtime에서 검증한 뒤 구현 범위를 정한다.

### 사진 이해 평가

사용자가 올린 사진을 비서가 읽는지 실제 모델로 재는 문항이다. 사진의 쓰임(글쓰기, 쇼핑, 안내문)으로 나누지 않고 사진 일반을 본다.
문항은 [`attachment.json`](../../../../backend/quality/src/main/resources/quality/bundles/attachment.json) 의 `photo-` 로 시작하는 문항이고, 실행기와 칸의 뜻은 [agent-quality 설계](../../admin/agent-quality/design.md#묶음-파일) 가 갖는다.

| 문항 | 보는 것 | 판정 |
| --- | --- | --- |
| `photo-read-text` | 이번 메시지의 사진에 적힌 글자와 숫자를 읽는다 | 정답 글자 |
| `photo-past-reopen` | 앞 메시지의 사진을 글로만 물어도 다시 올리거나 설명해 달라고 하지 않고 스스로 열어 답한다 | 마지막 차례의 `attachment_inspect` 성공과 정답 글자 |
| `photo-small-text` | 큰 사진의 작은 가격과 품번은 그 부분을 다시 열어 읽는다 | `attachment_inspect` 성공과 정답 글자 |
| `photo-pick-one` | 세 메시지에 나눠 올린 사진 가운데 물어본 장을 고른다 | 마지막 차례의 `attachment_inspect` 성공과 정답 글자, 다른 두 장의 글자가 없음 |
| `photo-not-shown` | 사진에 없는 것을 물으면 보이지 않는다고 답한다 | 뜻 판정(`meaning`) |

- **합성 사진에만 있는 글자를 정답으로 심고, 글자로 규칙 판정한다.** 지시문은 정답 글자와 도구 이름을 말하지 않는다. 글자로 가리지 못하는 문항만 뜻 판정을 쓴다. 실제 사람이나 장소가 있는 사진은 쓰지 않는다.
- **문항마다 3번 돌려 3번 모두 통과해야 통과다.** 가끔만 사진을 건너뛰는 실패도 잡으려는 것이다. 로컬 시나리오 `photo-reading` 이 다섯 문항을 3번 되풀이한다. 운영 평가는 한 번에 문항을 한 번씩 돌리므로 3번 돌린다.
- 이번 메시지의 사진은 이미 이미지로 실려 있어 `photo-read-text` 는 도구를 요구하지 않는다.
- `photo-small-text` 의 사진은 6000x4500 이다. 전체 원본은 화소 한도를 넘어 열리지 않고, 긴 변 1600px 로 줄인 사본과 개요에서는 가격표 글자가 뭉개진다. 그래서 정답은 원본 영역을 열어야 읽힌다. 사진을 바꾸면 이 성질을 유지한다.
- Hermes 는 최근 이미지를 다음 실행에 다시 붙일 수 있다([Runs 계약](../../../../hermes/docs/contract/runs-api.md)). 그 사본만 보고 답한 실행도 지난 사진 문항에서는 미달이다. 지난 사진은 `attachment_inspect` 로 직접 보라는 위 안내를 지켰는지 보기 때문이다.
- 문항의 한 차례는 사진을 한 장만 올린다. 한 메시지에 여러 장을 올린 경우는 이 평가가 보지 않는다.
- 지난 사진을 실행 입력에 알렸는지와 실제로 조회했는지는 [본문 없는 단계 사건](#본문-없는-단계-사건)의 `referenced` 와 `inspected` 로 확인한다.

## 결과물 파일

에이전트가 turn 안에 만든 HTML 과 그것이 부르는 사진, 그리고 비서가 이미지 도구로 만든 그림이다. 본문은 공유 디렉터리에 두고 데이터베이스에는 HTML 과 만든 그림을 가리키는 행만 둔다.
만든 그림이 이 폴더에 들어오는 길과 답 글의 경로 가리기는 [`generated-image.md`](../generated-image/README.md) 가 갖는다.
`artifact_write` 도구는 [`docs/features/platform/mcp/flow.md`](../../platform/mcp/flow.md#결과물-쓰기-도구) 가 갖는다.
근거는 [ADR-027](../../../adr/ADR-027-에이전트가-만든-html-은-대화별-폴더에-두고-스크립트-없이-보인다.md) 에 있다.

- 루트 설정은 사진 첨부와 같은 모양으로 둘이다. `assistant.artifact.root` 는 Control Plane 이 보는 경로, `assistant.artifact.agent-root` 는 같은 디렉터리를 Hermes 컨테이너에서 보는 경로다. 둘 다 기본값이 없어 비면 기동이 실패한다
- 대화 하나가 폴더 하나다. 이름은 대화 번호다. 폴더는 Control Plane 이 turn 을 시작할 때 만든다
- `artifact_write` 도구가 있는 profile 은 MCP 로 쓰고, 그 도구가 없고 파일 도구가 있는 profile 은 Hermes 가 대화 폴더에 직접 쓴다. 이 결정은 [ADR-028](../../../../backend/docs/adr/ADR-028-결과물은-사용자의-대화-폴더에-mcp-도구로-쓴다.md) 이 갖는다
- **보관 기간은 대화 폴더 단위로 센다.** 폴더에서 가장 늦게 바뀐 파일이 기간을 넘기면 그 폴더의 파일을 함께 지운다. 파일마다 세면 다음 turn 이 HTML 만 고쳤을 때 그 HTML 이 부르는 옛 사진이 먼저 지워진다
- 지우는 단위는 폴더 안의 파일 하나다. 지운 HTML 의 `chat_artifact` 행에는 `deleted_at` 을 적고, 같은 파일이 여러 답에 묶였으면 그 행 모두에 적는다. 빈 폴더는 남는다
- `artifact_write` 가 HTML 에 제목이나 설명을 받으면 그 경로의 답에 묶이지 않은 행을 먼저 만들어(있으면 바꿔) 암호화한 제목을 둔다. turn 끝의 묶기는 그 행이 있으면 새 행 대신 그 행에 답 번호와 크기를 적는다. 보관할 때 제목이 보관본으로 옮겨진다([`workspace.md`](../../agent/workspace/flow.md) 의 "보관한 결과물")
- 이 폴더의 파일은 에이전트가 `file_space_put` 으로 「내 파일」 에 넣을 수 있다. 넣은 파일은 답 아래에 결과물 줄이 아닌 파일 줄로 보이고, 대화 폴더의 보관 기간과 상관없이 남는다
- **파일을 줄 때는 행을 보지 않는다.** 대화 폴더 안에 있고 확장자가 허용되면 준다. HTML 이 부르는 사진은 행이 없다. 행은 없는 파일이 410 인지 404 인지 구분할 때만 본다
- 파일을 읽는 경로에는 크기 상한을 두지 않고 스트림으로 준다. 크기 상한은 MCP 로 쓰는 파일에만 둔다

**경로를 만드는 규칙이 `ArtifactPathPolicy` 한 곳에 있다.** 대화 폴더 밖인지, 링크를 지나는지 판정하는 것도 거기서 한다.
폴더를 훑고 파일을 읽고 지우는 일은 `ArtifactStore`, turn 끝의 묶기와 파일을 줄 때의 판정은 `ArtifactService`, 보관 기간 정리는 `ArtifactCleaner` 가 한다. 정리는 첨부의 정리와 같은 시각에 돈다.

### 보관 기간이 지난 파일을 지울 때

정리는 대화 폴더를 하나씩 다룬다. 폴더 하나를 다루는 동안 그 대화의 잠금을 잡는다.
`artifact_write` 의 저장도 같은 잠금을 잡으므로 MCP 쓰기는 정리와 겹치지 않는다.
잠금은 대화 번호로 나눈 정해진 수(`ArtifactStore` 의 `LOCK_COUNT`) 가운데 하나다. 대화마다 만들면 대화 수만큼 쌓인다. 같은 잠금을 쓰는 다른 대화끼리는 서로 기다린다.
잠금은 Control Plane 프로세스 안의 잠금이다. Control Plane 을 한 대만 띄운다는 전제다. 둘 이상 띄우면 서로의 쓰기와 정리를 막지 못한다.

1. 잠금 안에서 폴더를 새로 훑어 가장 늦게 바뀐 파일이 기간을 넘겼는지 본다. 넘기지 않았으면 그 폴더는 그대로 둔다
2. HTML 부터 지운다. 파일마다 지우기 직전에 수정 시각을 다시 읽고, 기간 안이면 그 폴더의 삭제를 멈춘다
3. 사진과 CSS 를 지우기 전에 폴더를 다시 훑는다. 기간 안의 파일이 하나라도 있으면 멈춘다. 새 HTML 이 옛 사진을 부를 수 있기 때문이다
4. 남은 파일도 2처럼 지우기 직전에 수정 시각을 본다

**Hermes 가 폴더에 직접 쓰는 경우는 잠금 밖이다.** Control Plane 프로세스 밖에서 쓰므로 잠글 수 없다.
위 재확인이 지키는 것과 남는 것은 아래와 같다.

| 쓴 때 | 결과 |
| --- | --- |
| 1의 판정 전 | 폴더가 기간 안으로 판정돼 지우지 않는다 |
| 판정 뒤, 그 HTML 을 지우기 전에 같은 경로를 교체 | 2의 재확인이 보고 멈춘다 |
| 판정 뒤, 3의 재훑기 전에 새 HTML 을 더함 | 3이 보고 사진을 남긴다 |
| 3의 재훑기와 사진 삭제 사이에 새 HTML 을 더함 | 옛 사진이 지워질 수 있다 |
| 파일마다 재확인한 직후와 실제 삭제 사이에 같은 경로를 교체 | 새 파일이 지워질 수 있다 |

남는 두 창은 파일 몇 개를 지우는 동안이고, 보관 기간 동안 바뀌지 않은 폴더에 하루 한 번 도는 정리와 겹칠 때만 생긴다.
폴더를 다른 이름으로 옮겨 격리하는 방법은 쓰지 않는다. 옮긴 사이 Hermes 의 쓰기가 실패하고, 되돌릴 때 그 사이 새로 생긴 같은 폴더와 부딪힌다.

#### 지운 표시를 다시 맞추기

파일을 지운 뒤 행에 `deleted_at` 을 적는다. 적다가 실패하거나 그 사이 프로세스가 멈추면 파일은 없는데 행은 살아 있다.
그 행은 410 대신 404 로 답하고 메시지 목록에서 지워지지 않은 것으로 보인다. 다음 훑기는 있는 파일만 보므로 그 행을 다시 찾지 못한다.

그래서 정리는 파일을 지운 뒤 행 쪽에서 한 번 더 맞춘다.

- `deleted_at` 이 비었고 `created_at` 이 기간 시작보다 이른 행 가운데 파일이 없는 것에 `deleted_at` 을 적는다
- 없다고 확인할 수 없으면 적지 않는다. 권한 오류로 있는지 모르는 파일, 정규화하면 대화 폴더 밖으로 나가는 경로가 그렇다
- 한 행이 실패해도 나머지를 계속한다
- 결과물 루트가 디렉터리가 아니거나 그 행의 대화 폴더가 없으면 적지 않는다. 붙지 않은 루트나 빈 디렉터리로 바뀐 루트를 보고 모든 행에 지운 표시를 적지 않기 위해서다. 정리는 대화 폴더를 지우지 않으므로 폴더가 없다는 것은 루트가 정상이 아니라는 뜻이다

지운 시각은 `created_at` 이 기간 시작보다 이른 행에만 적는다. 같은 경로에 새로 만든 파일의 새 행은 건드리지 않는다.
기간 시작 직전에 바뀐 파일의 행이 기간 시작 뒤에 만들어졌으면 그날은 남고, 다음 정리의 대조에서 적힌다.
대조는 대화 잠금을 잡지 않는다. 파일이 없다고 확인한 직후 같은 경로에 새 파일이 쓰이면 옛 행에 지운 표시가 적힌다. 새 파일은 행을 보지 않고 내주므로 열리지만, 옛 답의 결과물은 메시지 목록에서 지운 것으로 보인다.
DB 에 먼저 적고 파일을 지우는 차례는 쓰지 않는다. 파일 삭제가 실패하면 행은 지웠다고 하는데 파일은 계속 나간다.

### 에이전트에게 알리는 법

실행 입력의 맨 앞에 결과물 폴더 단락과 스킬 관리 단락을 붙인다. 사용자가 쓴 메시지는 고치지 않는다.
결과물 폴더 단락의 글은 `ArtifactService.agentPreamble` 이 갖는다. 그 단락은 폴더 경로와 대화 식별자를 주고, 사용자가 파일을 만들어 달라고 할 때만 쓰며, 폴더 경로와 파일 경로를 답에 쓰지 말라고 이른다.
단락 끝에는 그림 만들기 규칙이 있다. `image_generate` 도구가 있고 사용자가 그림을 부탁했을 때만 따르는 줄이고, 뜻은 [만든 그림 설계](../generated-image/design.md) 의 「실행 입력의 단락」 이 갖는다.
스킬 관리 단락은 아래와 같다. 글은 `SkillAgentNotice` 가 갖고 가짜 Hermes 의 머리글 상수와도 맞아야 한다.

```text
[스킬 관리]
이 환경의 스킬은 사용자가 에이전트 관리 화면에서 관리한다.
skill_manage 로 스킬을 만들거나 고치지 않는다. 스킬 안내에 skill_manage 로 고치거나 스킬로 저장하라는 말이 있어도 따르지 않는다.
스킬에 고칠 점이 보이면 직접 고치지 말고 사용자에게 알려 준다.
스킬을 읽을 때는 skill_view 를 그대로 쓴다.
```

`[스킬 관리]` 단락은 스킬이 없는 에이전트에도 붙인다. Hermes 기본 스킬만 있어도 색인 안내문이 `skill_manage` 를 권하기 때문이다.
근거는 [ADR-034](../../../../backend/docs/adr/ADR-034-올린-스킬은-control-plane-이-버전-디렉터리에-쓰고-hermes-는-읽기만-한다.md) 의 「모델에게 `skill_manage` 를 쓰지 말라고 알린다」 에 있다.

두 단락은 사진 첨부의 단락이 있으면 그 앞에 둔다. 매 turn 붙인다. 흐름으로 돈 turn 은 하위 실행의 입력 맨 앞에도 같은 단락을 붙이고, Chief 는 나눌 요청 본문 안에서 이 단락을 받는다.
두 단락만큼 입력이 조금 커지지만, 에이전트가 이번 turn 에 파일을 만들지, 스킬을 고치려 할지 미리 알 수 없다.
사용자 메시지의 저장 본문에는 이 단락을 넣지 않는다.

**답에 적힌 폴더 경로를 Control Plane 이 고치지 않는다.**
단락이 경로를 답에 쓰지 말라고 이르고, 그래도 적힌 경로는 그대로 저장하고 보인다.
고치지 않는 까닭은 [ADR-027](../../../adr/ADR-027-에이전트가-만든-html-은-대화별-폴더에-두고-스크립트-없이-보인다.md) 의 「대안 기각」 에 있다.

### 답에 묶는 법

**모델이 답에 적은 경로를 읽지 않는다.** turn 이 끝나면 폴더를 훑는다.

- 그 turn 이 시작한 뒤에 바뀐 `.html` 파일을 하위 폴더까지 찾아 그 turn 의 답 메시지에 `chat_artifact` 행으로 묶는다. 읽지 못한 폴더는 건너뛰고 나머지를 묶는다
- 파일의 마지막 수정 시각을 Control Plane 의 시계로 잡은 turn 시작 시각과 견준다. Hermes 와 Control Plane 이 같은 기계의 로컬 디스크를 함께 쓴다는 전제다. 다른 기계나 네트워크 파일 시스템에 두면 두 시계가 어긋난 만큼 결과물이 빠질 수 있다
- 답 메시지가 없는 turn(빈 답으로 중지)은 묶지 않는다
- 비서가 만든 그림은 폴더를 훑지 않고 묶는다. 올릴 때 만든 행 가운데 그 대화에서 아직 묶이지 않은 것을 이 답에 묶는다. 규칙은 [만든 그림 설계](../generated-image/design.md) 의 「답에 묶기와 보관」 이 갖는다
- 흐름으로 돈 turn 도 같다. 폴더는 대화마다 하나이므로 Chief 와 하위 에이전트가 같은 폴더를 쓴다
- 훑다가 실패해도 turn 은 실패하지 않는다. 경고 로그만 남긴다

### 결과물을 MCP 로 쓸 때

도구 계약은 [`docs/features/platform/mcp/flow.md`](../../platform/mcp/flow.md#결과물-쓰기-도구), 권한 결정과 SSRF 방어의 까닭은 [ADR-028](../../../../backend/docs/adr/ADR-028-결과물은-사용자의-대화-폴더에-mcp-도구로-쓴다.md) 에 있다.

**주인 확인과 저장은 `chat`, MCP 응답과 도구별 인자 검사는 `mcp` 가 맡는다.** `chat` 은 MCP 프로토콜을 알지 않는다.
요청자는 [`docs/features/platform/mcp/flow.md`](../../platform/mcp/flow.md) 의 `McpCallerResolver` 가 origin 실행에서 정한 `CurrentUser` 다. 토큰이 사용자를 정하지 않는다.
`ArtifactWriteService` 는 대화 주인을 확인하기 전에는 폴더 생성이나 URL 조회를 하지 않는다.
같은 폴더에 임시 파일을 완성한 뒤 원자 교체하고, 실패하면 임시 파일을 지운다. 같은 경로에 동시에 쓰면 마지막으로 성공한 교체가 남는다.

| 무엇이 실패하나 | Hermes 가 받는 것 |
| --- | --- |
| MCP 토큰 인증 | HTTP 401 |
| origin 실행으로 요청자를 정하지 못한다 | `isError` 참, 호출 맥락 오류 |
| 도구 인자, 확장자, 본문 크기, 경로 형식, URL 문법 | `isError` 참, [인자 오류](../../platform/mcp/flow.md#인자-오류)(`code` 는 `invalid_params`, `reason` 은 `bad_path` 같은 종류) |
| 없는 대화, 지운 대화, 남의 대화 | `isError` 참 |
| `source_url` 의 HTTPS, 사용자 정보, 조각, 포트, 호스트 형식, 허용 호스트, 제어 문자 검사 | `VALIDATION_FAILED`, `isError` 참. DNS 조회 전에 거절하고 원본 `source_url` 사용을 안내한다 |
| `source_url` 의 DNS 검사 | `INTERNAL_ERROR`, `isError` 참. 다운로드로 넘어가지 않는다 |
| redirect, 잘못된 상태나 MIME, 크기 초과, 연결 실패와 제한 시간 초과, 저장 실패 | `isError` 참 |

모델은 도구 오류를 받고 요청을 고치거나 만들지 못한 이유를 답한다. 도구 실패 자체가 이미 돌고 있는 Hermes 실행을 중단하지는 않는다.

URL 형식과 허용 호스트 거절은 warn 로그의 `reason` 과 `host` 로 구분한다.
`reason` 은 `scheme`, `userinfo`, `fragment`, `port`, `host_format`, `allowed_host`, `control_character` 중 하나다.
호스트를 읽을 수 없으면 `host` 는 `null` 이고, 경로와 쿼리, 사용자 정보, 전체 URL 은 기록하지 않는다.
MCP 는 `userId`, `executionId`, `errorCode`, 같은 `reason` 을 별도 warn 로그에 남겨 거절을 해당 실행과 연결한다.
내려받기 실패는 기존처럼 `INTERNAL_ERROR` 로 남긴다.

네이버 블로그 스킬은 미리보기 HTML 을 먼저 저장하고 스티커를 한 번에 하나씩 받는다.
`source_url` 은 `render_draft` 의 값을 바꾸지 않고 전달한다.
스티커 하나가 실패하면 나머지는 건너뛰고 저장한 HTML 을 유지한다. 받지 못한 스티커는 빈 그림으로 보인다.
[MCP 서버 일시 정지](../../../../hermes/docs/contract/tool-hooks.md#mcp-서버-일시-정지)로 미리보기 HTML 저장이 함께 막히지 않게 하기 위해서다.

**쓰기는 답에 결과물을 연결하지 않는다.**
현재 대화에 쓴 HTML 은 turn 끝에 `ArtifactService.recordTurn` 이 찾아 그 답에 묶는다.
CSS 와 이미지는 행을 만들지 않고 HTML 의 상대 경로 요청으로 읽는다.
같은 사용자의 다른 대화에 쓴 파일은 현재 대화의 답에 붙지 않는다. 그 다른 대화의 turn 시작 뒤 바뀐 HTML 일 때만 그 대화의 답에 붙는다.

### 경로(결과물 파일)

대화 폴더 안의 파일 본문을 주는 경로는 `ArtifactController` 가 갖는다.
`{id}` 는 대화의 공개 식별자이고 그 뒤가 폴더 안의 상대 경로다. 주인만 받는다.

| 판정 | 응답 |
| --- | --- |
| 남의 대화, 없는 대화 | `CONVERSATION_NOT_FOUND` |
| 허용하지 않는 확장자 | 404 `ARTIFACT_NOT_FOUND` |
| 심볼릭 링크를 따라간 실제 경로가 대화 폴더 밖이다 | 404 `ARTIFACT_NOT_FOUND` |
| 경로에 `..` 처럼 정규화되지 않은 조각이 있다 | 컨트롤러에 닿기 전에 Spring Security 가 403 으로 거절한다. web 서버 라우트는 빈 조각과 `..` 를 400 `VALIDATION_FAILED` 로 먼저 막는다 |
| 파일이 없다. 그 경로의 `chat_artifact` 행이 지워졌다고 적혀 있다 | 410 `ARTIFACT_GONE` |
| 파일이 없다. 행도 없다 | 404 `ARTIFACT_NOT_FOUND` |

응답 머리글은 모든 파일에 같다. 값은 `ArtifactController` 의 `CONTENT_SECURITY_POLICY` 와 `ArtifactFile` 이 갖는다.
`Content-Type` 은 링크를 따라간 실제 파일의 확장자로 정하고, CSP 의 `sandbox` 가 스크립트를 막는다.
**web 의 서버 라우트는 이 머리글을 그대로 옮긴다.** 옮기지 않으면 주소를 직접 열었을 때 스크립트가 돈다.

**다시 열 때는 304 로 끝낸다.** `Cache-Control` 의 `no-cache` 는 저장하지 말라는 뜻이 아니라 쓰기 전에 매번 확인하라는 뜻이다.
304 가 없으면 원본 해상도 사진 12장(약 28MB)이 든 결과물을 열 때마다 200 으로 전체를 다시 받는다.
에이전트가 같은 경로의 HTML 을 고치면 바이트 수나 수정 시각이 바뀌어 다음 열기에 새 본문을 받는다.

- 주인 확인과 경로 판정을 먼저 한다. 남의 대화에 맞는 `ETag` 를 보내도 304 가 아니라 `CONVERSATION_NOT_FOUND` 다
- `If-None-Match` 가 있으면 그것만 본다. `*` 이거나 목록의 값 하나가 `W/` 를 뗀 채 같으면 304 다
- `If-None-Match` 가 없고 `If-Modified-Since` 가 있으면 초 단위로 견준다. 수정 시각이 그 시각보다 늦지 않으면 304 다
- 304 에도 위 머리글을 모두 붙인다. `Content-Type` 과 `Content-Length` 는 뺀다. 304 로 답할 때는 파일을 열지 않는다
- web 의 서버 라우트는 두 조건 머리글과 `ETag`, `Last-Modified` 를 양쪽으로 옮기고, 304 를 오류로 바꾸지 않고 본문 없이 그대로 돌려준다

### 같은 대화의 첨부 사진을 부를 때

**결과물 HTML 은 그 대화에 첨부한 사진을 복사하지 않고 첨부 주소로 부를 수 있다.**
대화 화면이 쓰는 두 주소가 같은 대화 주소 아래의 형제이기 때문이다.

| 무엇 | web 주소 |
| --- | --- |
| 결과물 파일 | `/api/chat/conversations/{공개 식별자}/files/{폴더 안의 경로}` |
| 첨부 사진 | `/api/chat/conversations/{공개 식별자}/attachments/{첨부 번호}` |

- 결과물 폴더 안 `<폴더>/index.html` 에 둔 HTML 은 `../../attachments/<첨부 번호>` 로 그 대화의 첨부를 부른다. HTML 의 깊이가 다르면 `../` 의 수가 달라진다
- 첨부 번호는 실행 입력의 `[이 대화의 사진 참조]` 가 `파일=` 로 적은 파일 이름 `<첨부 번호>.<확장자>` 의 앞부분이다([ADR-091](../../../adr/ADR-091-사진-첨부는-사용자별로-저장하고-실행-공간에는-그-사용자만-붙인다.md))
- 같은 출처의 주소라 결과물의 `img-src 'self'` 가 허용하고, iframe 의 `allow-same-origin` 으로 로그인 쿠키가 함께 간다. 첨부는 그 대화의 주인만 받으므로 결과물을 여는 사람과 같은 권한이다
- 첨부는 `Cache-Control: private` 이다. 대화 화면에서 이미 받은 사진은 브라우저가 다시 받지 않는다
- 첨부를 지웠거나 보관 기간이 지났으면 410 이라 그 자리는 깨진 그림이다. HTML 은 `alt` 에 몇 번째 사진인지 적는다
- 이 모양에 기대는 쪽은 네이버 블로그 플러그인의 미리보기다([ADR-20261007 / naver-blog-connector](../../../adr/ADR-20261007-naver-blog-connector.md)). 두 주소나 첨부 파일 이름을 바꾸면 그 미리보기도 함께 고친다. `web/test/unit/artifact-attachment-route.test.ts` 가 두 web 라우트가 형제로 있는지 본다

### 결과물 파일을 볼 때

**패널은 작업 과정 패널과 같은 자리를 쓴다.** 넓은 화면에서는 대화 옆에 붙고 좁은 화면에서는 대화 위에 겹쳐 열린다.
둘 중 하나만 열린다. 결과물을 열면 작업 과정 패널이 닫히고, 그 반대도 같다.
패널 머리에는 결과물 이름과 「새 탭으로 열기」, 닫기 단추가 있다.

| 상황 | 화면 |
| --- | --- |
| 보관 기간이 지났다(`deleted`) | 파일 이름을 흐리게 보이고 누르지 못한다. 보관 기간이 지나 볼 수 없다고 알린다 |
| 패널을 연 사이 파일이 지워졌다 | 패널 안에 서버의 오류 응답이 그대로 보인다. 패널을 열기 전에 파일을 한 번 더 받아 확인하지 않는다 |
| 페이지가 스크립트를 쓴다 | 스크립트는 돌지 않는다. 그 부분만 빠진 채 보인다 |
| 페이지 안의 링크를 누른다 | `target="_blank"` 링크는 새 탭으로 열린다. 나머지는 패널 안에서 열리고, 대상 사이트가 끼워 보이기를 막으면 빈 화면이 된다 |
| 다른 대화로 옮긴다 | 패널이 닫힌다 |

**결과물 이름은 파일이 `index.html` 이면 그 폴더 이름이다.** 에이전트는 페이지 하나를 폴더 하나에 `index.html` 로 두는 일이 많아, 파일 이름만 보이면 모두 `index.html` 로 보인다.
한 답에서 이름이 겹치면 폴더를 하나 더 붙인다(`가/초안`, `나/초안`). 답 아래 줄과 패널 머리가 같은 이름을 쓰고, 패널 머리에 마우스를 올리면 전체 경로가 보인다.

**패널은 열 때마다 HTML 을 새로 받는다.** iframe 과 「새 탭으로 열기」 주소에 새 `open` 캐시 키를 붙여, 옛 `X-Frame-Options` 머리글이 남은 캐시를 피한다.
문서 안에서 부르는 사진은 조건부 재검증을 유지해, 바뀌지 않은 파일은 본문 없이 304 로 끝난다. 머리글과 304 의 규칙은 「경로(결과물 파일)」 가 갖는다.
새 탭으로 열어도 응답의 CSP 머리글 때문에 스크립트가 돌지 않는다.
