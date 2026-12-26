# 에이전트의 내 브라우저 조작

상태: 구현됨

사용자가 로그인한 「내 브라우저」 에서 에이전트가 탭을 정리하고 화면을 읽으며, 승인받은 화면에서 양식과 글 초안을 채우는 기능이다. 요구와 결정은 [스펙](spec.md), 모듈 경계와 단계별 설계는 [설계](design.md), 결정의 근거는 [ADR-20261128 / agent-browser](../../../../browser-image/docs/adr/ADR-20261128-agent-browser.md) 가 갖는다. 플러그인이 화면 탐색을 이 도구에 넘기고 안전 경계만 맡는 방향은 [ADR-20261213 / api-plugins-browser-playbooks](../../../../connectors/docs/adr/ADR-20261213-api-plugins-browser-playbooks.md) 가 갖는다.

covers: `docs/features/browser/agent-browser/spec.md`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/port/BrowserTabRequests.java`, `backend/core/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabRequester.java`, `backend/core/src/main/java/com/bifos/assistant/connector/action/application/BrowserTabRunners.java`, `backend/core/src/main/java/com/bifos/assistant/connector/action/application/BrowserPageActRunner.java`, `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserPageActs.java`, `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserActPlan.java`, `backend/core/src/main/java/com/bifos/assistant/runtime/application/BrowserToolSites.java`, `browser-image/service/page-*.ts`

탭 목록, 화면 읽기와 사진, 누르기와 조작, 탭 열기와 닫기를 도구로 주고, 스위치와 브라우저 차례, 공개 웹 주소, 사람 몫 단추를 Control Plane 이 지킨다.
스위치와 도구, 사람 몫 자동 멈춤의 실제 흐름은 [흐름 문서](flow.md) 가 그림과 함께 갖는다. 구현 순서는 스펙의 DECISION12 가 정한다.

처음 볼 곳은 이렇다.

- 도구 정의와 결과 글: `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java`, 도구 이름 목록은 `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpBrowserTabCalls.java`
- 화면 조작과 쓰기 판정: `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserPageActs.java`, 읽기 식은 `browser-image/service/page-read.ts`. 이 파일이 역할마다 나눈 같은 폴더의 `page-*.ts` 를 정해 둔 차례로 부르고 결과를 묶는다
- 공개 웹 주소 검사: `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserWebAddress.java`
- 여러 기능을 거치는 여정은 [맡긴 일이 끝나기까지](../../../flows/delegated-work.md) 가 한 장으로 보인다.

## 정한 규칙

- **묻지 않고 하는 것**: 화면 읽기, 이동, 글자 넣기, 저장, 게시는 승인 카드 없이 한다. 사람이 승인하는 것은 돈이 나가는 동작뿐이다([ADR-20261203 / money-only-approval](../../../adr/ADR-20261203-money-only-approval.md), 2026-12-03).
- **돈이 나가는 단추**: 구매를 맡기지 않은 화면에서는 비서가 누르지 않고 사람에게 넘긴다. 돈이 나가는지 알기 어려워도 넘긴다(2026-12-03).
- **사이트 차단 목록 없음**: 공개 웹 주소는 사이트 이름으로 막지 않는다. 은행과 카드 사이트를 막으면 지난 결제 내역처럼 사용자가 맡긴 읽기까지 막힌다(2026-12-02, 2026-12-09).
- **여전히 막는 주소**: 내부 주소는 열지 않고, 공식 플러그인이 맡는 사이트는 그 플러그인으로 보낸다(2026-12-01).
- **스위치 둘**: 사용자 스위치와 관리자의 전체 스위치가 모두 켜진 동안만 쓴다. 로그인한 화면이 모델 입력에 들어가므로 끌 길을 둔다(2026-11-28).
- **보이는 기록**: 사용자와 관리자에게는 사이트 이름만 보인다. 전체 주소와 화면 글에는 개인 정보가 들 수 있다(2026-11-28).
- **쓰기인지 정하는 법**: 읽기 식이 요소의 성질로만 정한다. 다른 문서로 가는 `http`, `https` 링크와 펼치기 단추, `<summary>` 만 쓰기가 아니고, 정할 수 없으면 쓰기로 본다(2026-12-01).
- **판정에 쓰지 않는 것**: 모델의 말, 단추 이름, 사이트 이름은 쓰지 않는다. 화면 글이 모델을 속일 수 있고, 이름 규칙은 사이트와 언어마다 달라진다(2026-12-01).
- **링크 열기**: `browser_page_click` 은 링크를 누르지 않고 읽어 둔 주소로 이동한다. 링크에 붙은 클릭 처리가 "팔로우" 같은 쓰기를 할 수 있어서다(2026-12-01).
- **감수하는 점**: 클릭 처리로만 다음 화면을 그리는 링크는 다른 화면이 뜰 수 있다. 펼치기 표시를 단 단추가 값을 바꾸면 읽기 도구로도 바뀐다(2026-12-01).

## 뒤에 할 것

네 PR(#908, #915, #921, #924)이 남긴 것과 배포 뒤 확인을 여기 한곳에 모은다.

- 배포 뒤 `agent-browser` 평가 묶음으로 은행의 공개 안내를 읽는지 확인한다. 탭이 없다고 알려 주면 비서가 사용자에게 열어 달라고 하지 않고 직접 열고 읽었는지도 도구 기록과 답으로 확인한다. 평가 사용자의 브라우저와 그룹의 에이전트 사용 스위치를 켜고, 브라우저가 탭을 열 수 있는 상태에서 실행한다. 은행 계정은 연결할 필요가 없다.
- 배포 뒤 실제 「내 브라우저」 에서 한 번씩 해 본다. 실제 브라우저에서만 보이는 동작이라 기능 묶음 문항으로 대신하지 않는다. 결제는 하지 않는다.
  - 스위치를 켜고 대화에서 탭 목록을 물어 실제 탭과 같은지, 탭 하나를 닫아 달라고 하면 그 탭만 닫히는지 본다
  - 로그인한 페이지 하나를 읽어 글과 요소가 오는지, 내부 주소의 탭이 목록에 없는지 본다
  - 공개 신청 양식 하나에 승인받은 글자 넣기를 해 값이 들어가는지, 쇼핑 사이트의 결제 단추를 마지막 단계로 둔 카드를 승인하면 단추를 누르지 않고 넘기기 카드가 뜨는지 본다
  - 화면 사진을 한 번 찍어 모델이 사진 내용을 답하고 실행 기록에 사진이나 `MEDIA:` 경로가 없는지 본다. 비밀 칸을 검사하지 못한 화면을 끼운 페이지는 사진이 거절되는지도 본다. 다른 프로세스에서 도는 끼워진 화면은 frame 목록에 나오지 않을 수 있다. [화면 사진 설계](design.md#pr4-화면-사진)
  - 관리자 화면에서 사이트 하나를 더한 뒤 그 사이트를 여는 요청이 막히는지, 도구 줄과 실행 기록에 호스트 이름만 보이는지 본다
- 2026-11-30 운영 확인에서 네이버 첫 화면의 `browser_page_read` 가 오류로 끝났다. 원인은 확인 중이다.
- 배포 뒤 LinkedIn 이 아닌 공개 페이지에서 접힌 글 펼치기, 링크로 옮기기, 탭 열기·닫기가 카드 없이 되는지 본다.
- 네이버 쇼핑 화면 탐색은 [기본 비서의 브라우저 쇼핑](../../connectors/shopping-order-by-model/README.md)이 맡는다. 커리어 플러그인의 화면 탐색 전환은 해당 기능에서 다룬다. 방향은 [ADR-20261213 / api-plugins-browser-playbooks](../../../../connectors/docs/adr/ADR-20261213-api-plugins-browser-playbooks.md) 가 갖는다.
