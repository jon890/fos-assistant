# 아이폰 화면으로 앱 조사하기

research 2단계에서 공개 자료로 알 수 없는 실제 동작을 볼 때만 읽는다. 아이폰 미러링으로 앱을 조작하고 화면의 글자를 모은다.
앱마다 다른 탭 구조, 좌표, 누르면 안 되는 단추는 `references/app-<이름>.md` 가 갖는다. 앱 파일이 없으면 [`app-pickle.md`](app-pickle.md) 와 같은 절로 새로 만든다.

**사용자 계정으로 움직이는 실제 앱이다.** 누르는 것 하나가 메시지 전송이나 전화, 결제가 될 수 있다. 확실히 안전한 것만 누르고, 애매하면 누르지 않고 사용자에게 부탁한다.

## 시작 전 확인

- **맥 부하를 줄인다.** 미러링 캡처와 입력은 맥을 많이 쓴다. 조사하는 동안 돌고 있는 worker 를 둘 이하로 줄여 달라고 사용자에게 먼저 알린다.
- **권한.** 맥의 손쉬운 사용 권한이 `Orca` 와 `Orca Computer Use` 둘 다 켜져 있어야 입력이 들어간다. 입력이 안 먹으면 이것부터 본다.
- **미러링 창.** iPhone 미러링 창이 지금 데스크톱 공간에 떠 있어야 한다. 다른 공간에 있으면 입력이 거절된다.
- **사용자가 맥과 아이폰을 쓰지 않는 시간에 돌린다(예: 밤).** 입력할 때마다 미러링 창이 앞으로 나와 사용자의 작업을 가로채고, 아이폰을 직접 쓰면 미러링이 끊긴다. `mirroir-mcp doctor` 의 "window records (your front app stays in front)" 항목은 이 macOS 가 앞 앱을 두고 입력하는 방식을 지원한다는 뜻일 뿐이다. 2026-12-06 실측에서는 그 항목이 통과했는데도 입력 때 창이 앞으로 나왔다.

```bash
# cwd: 저장소 root
M=.claude/skills/research/scripts/mirror.ts
node "$M" window
```

## 화면 읽기와 누르기

화면 찍기와 누르기는 `scripts/mirror.ts` 가 한다. 휠로 안 넘어가는 화면만 아래 "넘기기와 긴 목록" 의 `scripts/mirroir.ts` 를 쓴다.

명령과 인자는 그 파일 머리 주석(인자 없이 실행하면 보인다)이 갖는다.
`orca computer` 의 click, drag 는 쓰지 않는다. 누르는 시간이 길어 아이폰이 길게 누르기로 받는다(앱에 따라 공유 창이 뜬다).
`orca computer scroll` 은 아래 "넘기기와 긴 목록" 의 `record --orca-scroll` 로만 쓴다. 그 도구가 `--no-screenshot` 을 붙인다. 붙이지 않으면 정지 화면을 찍어 Pickle 이 공유 창을 띄운다.

한 번 누를 때마다 이 순서를 지킨다.

1. `see` 로 지금 화면을 찍고 캡처를 읽는다. 찍은 뒤 앱이 덮는 창을 띄우면 다음 입력 전에 앱 reference 의 방법으로 닫는다. Pickle 은 찍을 때마다 공유 창을 띄운다(앱 reference 의 "화면을 찍으면 뜨는 공유 창").
2. 캡처에서 누를 자리와 그것이 무엇인지 확인한다. 앱 reference 의 좌표는 출발점일 뿐이고, 캡처로 다시 확인한다. 가로로 넘어가는 칩 줄처럼 자리가 바뀌는 곳이 있다.
3. 누를 수 있는 것인지 아래 기준으로 판정한다.
4. `tap` 하고 다시 `see` 로 결과를 찍는다.

```bash
# cwd: 저장소 root. NAME 은 화면을 나타내는 영문 이름, X 와 Y 는 바로 앞 캡처에서 읽은 좌표다
M=.claude/skills/research/scripts/mirror.ts
NAME="explore-1"; X=140; Y=838
node "$M" see "$NAME"
node "$M" tap "$X" "$Y"
node "$M" see "$NAME-after"
```

**누를 수 있는 것**은 아래 탭, 뒤로, 메뉴 열기, 목록 항목 열기, 분류 칩, 덱의 이전과 다음뿐이다.
**누르지 않는 것**은 채팅 안의 선택지, 시작하기, 보내기, 통화, 결제, 공유, 토글, 승인, 새로 만들기다. 채팅 선택지는 누르는 순간 사용자 메시지로 보내지고, 나머지는 되돌릴 수 없는 행동이 된다.
앱마다 더 막을 단추는 앱 reference 의 "누르지 않는 것" 절이 갖는다.

**아이폰이나 미러링 화면이 예상과 다르면 아무것도 누르지 않는다.**

- 다른 앱(전화 통화 기록, 메시지 등)이 떠 있으면 누르지 않고, 그 캡처를 바로 지운다. 사용자에게 조사할 앱으로 돌려 달라고 부탁한다.
- 미러링 창에 "iPhone 사용 중" 같은 끊김 화면이 보이면 사용자가 아이폰을 직접 쓰는 중이다. 아이폰을 직접 쓰면 미러링이 끊긴다. 다 쓰고 미러링을 다시 연결해 달라고 부탁하고 기다린다.

## 넘기기와 긴 목록

목록과 상세 화면은 `wheel` 로 넘긴다. 음수 px 면 아래 내용으로 넘어가고, 60px 를 9회 보내면 대략 한 화면이다.
`flick` 은 쓰지 않는다. Pickle 채팅과 목록에서 움직이지 않았다.

긴 대화는 **글자로 모은다.** 이미지를 읽는 것보다 토큰이 크게 준다. 이미지는 화면 구조가 중요한 몇 곳(카드 모양, 단추 배치)만 `see` 로 찍는다.
`scripts/mirroir.ts` 는 공개 도구 [mirroir-mcp](https://github.com/jfarcand/mirroir-mcp)를 `npx -y mirroir-mcp` 로 받아 자기 자식 프로세스로만 띄운다. Claude 설정에 MCP 서버로 등록하지 않는다. 화면 글자 읽기와 녹화를 맡는다. 명령과 인자는 그 파일 머리 주석이 갖고, 앱마다의 넘기기 좌표와 글자 영역은 앱 reference 가 갖는다.

**휠이 반응하지 않는 긴 채팅(Pickle 기본 채팅)은 녹화를 켠 채 `orca computer scroll` 로 끝까지 넘긴다. 이것이 기본 방법이다.** 사용자가 넘기지 않아도 된다.

`mirroir.ts record --orca-scroll` 한 명령이 아래를 모두 한다.

1. 녹화를 켜고 `orca computer scroll --no-screenshot` 으로 넘긴다. 미러링 창을 앞으로 가져오지 않고, 정지 화면을 찍지 않아 Pickle 의 공유 창도 뜨지 않는다.
2. 녹화를 `--chunk` 번 넘길 때마다 끊고 프레임을 뽑는다. 이웃 프레임과 거의 같은 프레임이 이어진 구간(멈춘 화면)마다 한 장만 남기고, 넘기는 중의 프레임은 버린다.
3. 한 묶음에서 새 화면이 하나도 나오지 않으면 끝까지 본 것으로 치고 멈춘다.
4. 남긴 화면마다 글자를 읽고, 겹친 줄을 지워 이어 붙여 `all.txt` 를 만든다. 겹침은 가장 긴 공통 부분 수열로 찾아, OCR 이 한 화면에서만 한 줄을 다르게 읽거나 더 읽어도 이어 붙인다.

`all.txt` 에 "빠졌을 수 있음" 표시가 남은 자리는 그 근처에서 다시 돌린다.
실측 수치와 앱마다의 좌표, pages 값은 앱 reference 가 갖는다.

```bash
# cwd: 저장소 root. 값은 앱 reference 의 "채팅 넘기기" 절에서 읽는다
R=.claude/skills/research/scripts/mirroir.ts
MAX_SCROLLS=600; ORCA_SCROLL="205,450,50"; AREA="195,750"; HEIGHT=898
node "$R" record "$MAX_SCROLLS" --orca-scroll "$ORCA_SCROLL" --area "$AREA" --height "$HEIGHT"
```

OCR 은 같은 줄을 공백과 기호(물결표, 가운뎃점)만 다르게 읽는다. 그래서 `ocr` 과 `text` 는 공백과 기호를 지운 값으로 겹침을 찾는다. 2026-12-12 녹화 224장에서 이렇게 비교하면 223쌍 중 222쌍이 겹쳤다.

넘기지 못했거나 쓰지 않는 방법이다. 한 줄씩 남긴다.

- 사용자가 맥 트랙패드로 넘기는 동안 `record --wait` 로 녹화하기: 동작하지만 사용자가 붙어 있어야 한다. 자동 넘기기가 막힐 때만 쓰고, 그 뒤 `mirror.ts frames` 와 `mirroir.ts ocr` 로 글자를 얻는다.
- `mirror.ts trackpad`(`record --scroll`, `text --scroll`): 녹화 중에는 한 번도 움직이지 않았다(2026-12-12).
- `mirror.ts swipe`, `flick`, mirroir-mcp 의 `swipe`: Pickle 기본 채팅을 넘기지 못했다(2026-12-07, 2026-12-12).
- 아이폰 전체 키보드 접근의 쓸기 단축키: 녹화 중 채팅이 움직이지 않았고 포커스가 입력창에만 잡혔다(2026-12-12).
- `orca computer scroll` 을 멈춤 없이 이어 보내고 녹화의 모든 프레임을 이어 붙이기: 넘기는 중의 프레임 때문에 빠짐 표시가 많이 붙었다(2026-12-12). 그래서 멈춘 화면만 쓴다.

**녹화 중 누르기와 키 입력.** 상세 창 열기, Esc 로 닫기, 칩 누르기처럼 넘기기가 아닌 동작을 녹화로 볼 때는 `record --run` 에 `mirror.ts` 동작을 `;` 로 이어 준다. 동작 사이에 화면이 바뀔 시간을 `wait <ms>` 로 둔다.
녹화가 끝나면 도구가 `frames` 로 프레임 폴더를 만들고 녹화 파일을 지운다. 동작이 실패하거나 `--timeout` 안에 끝나지 않으면 녹화 파일을 남기고 경로를 보인다. 정지 화면을 찍지 않아 Pickle 이 사용자가 보는 동안에도 공유 창을 띄우지 않는다.

```bash
# cwd: 저장소 root. X 와 Y 는 바로 앞 캡처에서 읽은 누를 자리, ACTIONS 는 녹화 중 돌릴 동작이다
R=.claude/skills/research/scripts/mirroir.ts
X=140; Y=838
ACTIONS="tap $X $Y; wait 1500; key 53; wait 800"
node "$R" record --run "$ACTIONS" --timeout 60
```

**화면별 글자 방식(`text`).** 화면마다 OCR 글자만 저장하고 겹친 줄을 지워 `all.txt` 로 이어 붙인다. 찍을 때마다 덮는 창이 뜨는 앱에서는 `--dismiss` 와 `--cover` 로 닫으며 읽는데, 창이 뜰 때까지 기다려야 해서 Pickle 에서는 화면 하나에 약 12초 걸렸다. 자동 넘기기가 움직이는 화면에서만 쓴다.

- 한 번에 화면 반 장쯤 넘긴다. 한 장 가까이 넘기면 중간 내용이 빠졌다(2026-12-06 실측).
- 앞 화면의 가장자리 줄이 다음 화면에 없으면 빠진 곳이다. 도구가 반 걸음 되돌려 그 자리만 다시 읽고, 그래도 겹치지 않으면 `all.txt` 에 표시를 넣는다. 표시가 남은 자리는 그 근처로 가서 다시 모은다.

```bash
# cwd: 저장소 root. 값은 앱 reference 의 "채팅 넘기기" 절에서 읽는다
R=.claude/skills/research/scripts/mirroir.ts
MAX_SCREENS=200; SCROLL="205,400,450"; AREA="195,750"
node "$R" text "$MAX_SCREENS" --scroll "$SCROLL" --area "$AREA" --settle 0 --dismiss 53,4500 --cover 공유하기 --same 4
```

사용자가 미러링 창에서 넘길 수 없으면 아래 방법 가운데 하나를 부탁한다.

- **사용자가 넘기는 동안 자동 캡처.** `loop` 를 켜 두고 사용자가 트랙패드로 천천히 넘긴다. 2초마다 찍고, 거의 같은 화면은 지운다. 찍을 때마다 덮는 창이 뜨는 앱(Pickle)에서는 쓰지 않는다.
- **아이폰 화면 녹화.** 사용자가 아이폰에서 화면을 녹화해 맥으로 보내 주면 `frames` 로 프레임을 뽑고 `ocr` 로 글자를 얻는다.

```bash
# cwd: 저장소 root. SECONDS_TO_RUN 은 사용자가 넘길 시간(초), VIDEO 는 받은 녹화 파일이다
M=.claude/skills/research/scripts/mirror.ts
SECONDS_TO_RUN=120
node "$M" loop "$SECONDS_TO_RUN"
VIDEO="$HOME/Downloads/screen-recording.mov"
if [ -f "$VIDEO" ]; then node "$M" frames "$VIDEO"; fi
```

## 캡처와 메모 다루기

- 캡처와 글자 파일은 `.orch/previews/<앱>/` 에 쌓인다. git 이 무시하는 자리라 커밋되지 않지만, 개인 정보가 담긴 것(채팅 캡처와 채팅 글자 폴더, 연락처, 금액, 주소)은 메모를 적은 뒤 바로 지운다.
- 조사 메모는 자료로 본 메모와 같은 `.orch/previews/assistant-compare/<앱>.md` 에 더한다. 비교 단계가 그 폴더만 읽는다. [자료 조사의 표](survey.md)에 기능 하나를 한 줄로 더하고, 출처 칸에는 캡처 이름이나 공개 자료 주소를 적는다. 개인 화면에서 본 값은 옮기지 않고 "일정 카드에 날짜와 장소가 보인다" 처럼 구조만 적는다.
