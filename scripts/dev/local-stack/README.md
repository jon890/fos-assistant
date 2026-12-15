# 로컬 실제 검증

동작을 바꾸는 PR 은 가짜 Hermes 테스트만으로 열지 않는다. 이 맥에서 실제 Control Plane, 실제 Hermes(실제 모델 호출), 실제 Chromium 을 띄워 바꾼 흐름의 칸마다 돌려 본 뒤 연다.
사이트 칸은 실제 사이트와 사용자의 실제 계정으로 돈다. 가짜 사이트는 검증 근거로 쓰지 않는다.
이 문서는 그 스택을 띄우는 법과 시나리오를 돌리는 법을 갖는다. 여기 적은 포트와 이름은 이 맥에서만 쓰는 로컬 값이다.

## 처음 띄우기

맥에 Docker(Desktop 등 compose 가 되는 런타임), Java 와 Node(버전은 `.tool-versions`), Git 이 있어야 한다. Control Plane jar 는 저장소의 Gradle wrapper 가 만든다.

1. `~/.config/fos-assistant/local.env` 를 만들고 mode 600 으로 둔다. 칸은 아래 "사용자 파일" 표에 있다.
2. 저장소 root 에서 `node scripts/dev/local-stack.ts up` 을 돌린다. 이미지를 처음 만들 때만 오래 걸리고(실측 30분 안팎), 그 뒤에는 몇 분 안에 뜬다.
3. Codex 계정을 연결한다(아래 "모델 계정"). 연결한 뒤 `up` 을 한 번 더 돌린다.
4. 회귀를 돌린다(아래 "시나리오 돌리기"). Google 로그인 없이 돈다. 화면을 쓰려면 Google 칸을 채우고 `http://localhost:47300` 에 `ASSISTANT_FIRST_ADMIN_EMAIL` 의 계정으로 들어간다.
5. Claude 구독을 쓰려면 설정의 "AI 구독" 에 토큰을 넣고 관리자 "모델" 화면에서 Claude 범주를 켠다.

`up` 은 빈 DB 에서도 실제 모델로 돌 수 있게 아래를 맞춘다. 이미 있는 값은 건드리지 않는다.

| 맞추는 것 | 값 |
| --- | --- |
| Hermes root 설정의 `model` 절 | 운영과 같은 `openai-codex` 와 기본 모델. 새 profile 이 이 절을 물려받는다. 없으면 실행마다 "not connected to any AI provider" 로 끝난다 |
| 그룹 모델 단계표 | 비었을 때만 Instant, Medium, High 칸을 Codex 모델 하나와 추론 강도 low, medium, high 로 채우고 기본 칸을 Medium 으로 둔다. Codex 로그인 전이면 채우지 못했다고 알리고, 로그인 뒤 `up` 을 다시 돌리면 채운다 |

MySQL 컨테이너에는 root 비밀번호(`MYSQL_ROOT_PASSWORD`)만 주고 클라이언트 기본 비밀번호(`MYSQL_PWD`)는 주지 않는다. 주면 빈 볼륨의 첫 초기화에서 공식 이미지의 초기화 스크립트가 root 접속을 거절당해 사용자를 만들지 못한다. 그렇게 첫 초기화가 멈춘 볼륨은 `down` 뒤 볼륨 `fos-local-mysql` 을 지우고 다시 띄운다.

## 띄우고 내리기

구성은 [`compose.yml`](compose.yml) 이 갖는다. `local-stack.ts` 는 그 앞의 준비(사용자 파일 칸 검사, 로컬 비밀값, 고정 commit 원본, 대시보드 plugin 묶음, 플러그인 묶음, Control Plane jar)만 하고 compose 를 부른다.

```bash
# cwd: 저장소 root
node scripts/dev/local-stack.ts up                 # 모두 띄운다. 바뀐 것만 다시 만든다
node scripts/dev/local-stack.ts up backend         # Control Plane 만 다시 만들어 띄운다(Gradle bootJar 뒤 컨테이너 교체)
node scripts/dev/local-stack.ts compose build web  # 같은 env 파일로 docker compose 를 그대로 부른다
node scripts/dev/local-stack.ts status
node scripts/dev/local-stack.ts logs hermes --follow   # mysql, docker-proxy, hermes, backend, web
node scripts/dev/local-stack.ts down               # 컨테이너만 내린다. 로컬 데이터는 남는다
node scripts/dev/local-stack.ts reset-db           # Control Plane DB 와 그것이 만든 profile, profile 키만 비우고 다시 띄운다
```

| 서비스 | 만드는 법 | 맥에서 여는 주소 |
| --- | --- | --- |
| mysql | `mysql:8.4`. 데이터는 볼륨 `fos-local-mysql` | 열지 않는다 |
| hermes | `hermes/tests/hermes_contract.py` 의 상류 버전 이미지에 [`hermes.Dockerfile`](hermes.Dockerfile) 이 Claude Code CLI, Python 패키지, managed 설정, bun 을 더한다. `hermes/bundle.sh` 묶음, 고정 commit 의 provider 플러그인, `connectors/Dockerfile` 의 플러그인 묶음을 붙인다 | 열지 않는다 |
| docker-proxy | [`docker-proxy.ts`](docker-proxy.ts). Control Plane 이 사용자 브라우저(`browser-image/Dockerfile`)를 띄우는 중계 | 열지 않는다 |
| backend | 맥에서 `./gradlew :app:bootJar` 로 만든 jar 를 Java 컨테이너로 띄운다. 브라우저 컨테이너의 망 주소로 붙어야 해서 같은 망에 둔다 | loopback 의 47380 포트(`FOS_LOCAL_BACKEND_PORT` 로 바꾼다) |
| web | `web/Dockerfile` | `http://localhost:47300`(`FOS_LOCAL_WEB_PORT` 로 바꾼다) |

화면만 고칠 때는 web 컨테이너 대신 `web/` 에서 `pnpm dev` 를 띄워도 된다. Control Plane 주소는 위 backend 포트다.
로컬 데이터(Hermes 집, 첨부, 브라우저 프로필, 만든 비밀값, 받은 원본)는 `~/.local/share/fos-assistant/local-stack/` 에 남는다. `down` 뒤 `up` 해도 로그인, 연결, 대화가 그대로다.
테스트 데이터만 비우려면 `reset-db` 를 쓴다. DB 를 지웠다 만들고, Control Plane 이 만든 Hermes profile(관리 표식이 있는 것)과 profile 키를 지운 뒤 다시 띄운다. Hermes root 의 Codex 로그인과 root 설정, 브라우저 프로필은 남긴다. DB 만 비우고 profile 을 남기면 첫 관리자 만들기가 "profile already exists" 로 실패한다.
Codex 로그인까지 처음부터 다시 하려면 `down` 뒤 그 폴더의 `hermes-home/`, `profile-keys/` 와 볼륨 `fos-local-mysql` 을 지운다. 첫 관리자는 빈 DB 에서만 들어간다.
Control Plane 은 real profile(`backend/core/src/main/resources/application-real.yml`)로 뜬다. 로컬 망 안의 주소와 컨테이너 안 경로는 그 파일이, 비밀값과 맥의 경로, 이미지 태그는 compose 의 환경 변수가 갖는다.

## Langfuse

모델 호출마다 보낸 지시문, 입력과 출력 토큰, 걸린 시간을 보려고 자체 호스팅 Langfuse 를 붙일 수 있다. 기본은 꺼져 있다.

```bash
# cwd: 저장소 root
node scripts/dev/local-stack.ts langfuse up      # Langfuse 를 띄우고 Hermes 에 plugin 을 켠다. 켜짐은 다음 up 에도 이어진다
node scripts/dev/local-stack.ts langfuse status  # 켜짐과 컨테이너별 메모리
node scripts/dev/local-stack.ts langfuse down    # Hermes 의 plugin 을 끄고 Langfuse 를 내린다. 기록은 남는다
```

- 화면은 `http://localhost:47330` 이다(`FOS_LOCAL_LANGFUSE_PORT` 로 바꾼다). 로그인 주소와 비밀번호는 데이터 자리의 `langfuse/login.txt` 를 열어 본다. 스크립트는 출력하지 않는다.
- 구성은 [`langfuse.yml`](langfuse.yml) 이 갖는다. 공식 docker compose 에서 화면, worker, Postgres, ClickHouse, Redis, MinIO 만 남겼다.
- 켜면 Hermes 이미지에 든 Langfuse SDK 와 Hermes 카탈로그의 Langfuse plugin 을 쓴다. 고정한 plugin 원본과 SDK 버전은 [`langfuse.ts`](langfuse.ts) 가 갖는다.
  - 키는 [`langfuse-hermes.yml`](langfuse-hermes.yml) 이 Hermes 의 관리자 고정 env 로 붙여 모든 profile 이 같은 프로젝트로 보낸다.
  - 이미 있는 에이전트 profile 은 `local-stack.ts` 가, 새로 만들 profile 은 고친 설치 묶음의 설정 틀이 plugin 을 켠다. 판정 전용 profile 은 켜지 않는다.
  - 켜고 끄면 Hermes 를 다시 만든다. 다시 띄운 뒤 에이전트 profile 마다 `MCP: registered N tool(s)` 가 0 이 아닌지 보고 알린다.
- plugin 은 지시문(system, developer)과 대화 메시지, 도구 호출, 토큰(캐시 읽기와 추론 토큰 포함), 시간을 남긴다. 모델에 보낸 도구 정의(도구 설명)는 남기지 않는다. 지시문 크기는 각 호출의 metadata 의 `system_prompt_chars` 로 본다.
- Codex 처럼 지시문을 developer 메시지로도 보내는 provider 는 화면에 System 이 두 번 보인다. plugin 이 지시문을 앞에 한 번 더 붙여 보이는 것이고, 모델에 두 번 보내는 것은 아니다.

데이터는 맥 밖으로 나가지 않는다.

- 기록과 비밀값은 데이터 자리의 `langfuse/` 아래에만 둔다. 화면만 127.0.0.1 에 연다.
- worker 와 저장소 컨테이너는 바깥 연결이 없는 내부 망에만 둔다. 화면 컨테이너만 Hermes 가 기록을 보내도록 로컬 스택 망에도 붙는다.
- 바깥으로 나가는 전송 설정을 모두 끈다. Langfuse 사용 통계(`TELEMETRY_ENABLED`), Next.js 사용 통계(`NEXT_TELEMETRY_DISABLED`), 이미지에 든 Datadog 추적기(`DD_TRACE_ENABLED` 등), 오류 보고(`SENTRY_DSN`), 화면 사용 분석(`NEXT_PUBLIC_POSTHOG_KEY`)이다. 띄운 컨테이너에서 이 이름들이 꺼짐이나 빈 값인 것을 확인했다(2026-12-15).
- Hermes 의 plugin 은 `langfuse.ts` 가 정한 로컬 주소로만 보낸다.

메모리는 6개 컨테이너 합계 약 2.5GiB 다(2026-12-15 실측, 대화 몇 번 뒤). ClickHouse 와 화면이 각각 1GiB 안팎이다. 쓰지 않을 때는 `langfuse down` 으로 내린다.

## 사용자 파일

`~/.config/fos-assistant/local.env` 에 사람이 값을 넣는다. 스크립트는 칸이 있는지만 보고 값을 출력하지 않는다. `ASSISTANT_FIRST_ADMIN_EMAIL` 이 비었으면 칸 이름만 알리고 멈춘다.
Google 칸은 비어도 뜬다. 그때는 로컬 web 의 Google 로그인만 꺼졌다고 경고한다. 회귀 실행은 로컬 비밀값으로 관리자 토큰을 만들어 로그인 없이 돈다.
파일을 그룹이나 다른 사람이 읽을 수 있으면(mode 600 이 아니면) 멈춘다.

| 칸 | 뜻 |
| --- | --- |
| `AUTH_GOOGLE_ID`, `AUTH_GOOGLE_SECRET` | 고를 수 있다. Google OAuth 웹 클라이언트이고, 로컬 web 에 로그인할 때만 쓴다. 승인된 리디렉션 URI 에 `http://localhost:47300/api/auth/callback/google` 을 넣는다 |
| `ASSISTANT_FIRST_ADMIN_EMAIL` | 반드시 채운다. 로컬 첫 관리자이자 회귀 실행이 관리자 토큰을 만드는 계정 |

## 모델 계정

운영과 같은 길로 넣는다. Hermes 컨테이너 환경에 모델 자격 증명(`ANTHROPIC_*`, `CLAUDE_*`)을 두지 않고, 다른 곳의 로그인 파일을 복사하거나 붙이지 않는다.
운영 저장소에만 있는 조정(운영 이미지의 기능 목록, 부팅 패치, 운영 전용 plugin)은 넣지 않았다. 그 차이로 운영과 다르게 도는 것이 보이면 운영 저장소에 확인한다.

- Codex(가족 공용): Hermes root 의 공용 provider `openai-codex` 에 기기 코드로 로그인한다. 아래 명령이 보여 주는 주소와 코드를 브라우저에 넣는다. 같은 OpenAI 계정으로 다른 곳에도 로그인해 두었으면 한도를 함께 쓰고, 앞선 로그인이 끊길 수 있다.

  ```bash
  node scripts/dev/local-stack.ts login codex
  ```

- Claude 구독(사용자마다): 맥에서 `claude setup-token` 으로 로컬용 토큰을 새로 만들어 로컬 web 설정의 "AI 구독" 에 넣는다. Control Plane 이 그 사용자의 비공개 에이전트 profile 에 넣는다([Claude 구독](../../../docs/features/admin/claude-subscription/README.md)).

서비스(네이버, 쿠팡, Gmail 등)는 로컬 web 에서 사람이 직접 로그인하고 연결한다. 저장한 로그인은 그 뒤 사람 없이 쓰인다. 운영자 값(`operator_env`)이 필요한 플러그인은 로컬 목록에 넣지 않는다.
결제 비밀번호 입력과 최종 결제 승인은 어떤 경우에도 자동으로 하지 않는다.

## 시나리오 돌리기

```bash
node scripts/dev/local-regress.ts                         # 사람 없이 도는 시나리오 전체
node scripts/dev/local-regress.ts --scenario chat-today-date --repeat 1
node scripts/dev/local-regress.ts --changed               # origin/main 대비 바꾼 파일에 걸린 시나리오만. PR 열기 전에 돌린다
node scripts/dev/local-regress.ts --with-human            # 사람 단계가 있는 시나리오도 돈다. 사람 단계 앞에서 멈춘다
node scripts/dev/local-regress.ts --provider openai-codex --model <모델 id>   # 모델을 고정한다. 사람 계정 칸과 함께 주면 거절한다
node scripts/dev/local-regress.ts schedule install        # 매일 03:00 사람 없이 도는 시나리오 전체를 돌린다(launchd)
```

시나리오는 품질 평가 API(`/api/v1/admin/quality/evals`)로 평가 전용 사용자에게 돌린다. 평가 사용자에게는 개인 Claude 구독 토큰과 사람이 저장한 로그인이 없다. 그래서 회귀는 공용 Codex 나 `--provider`, `--model` 로 고정한 모델로 돈다.
사람 계정 칸(`human` 이 참인 시나리오)은 `--with-human` 일 때 로그인한 관리자 본인 계정으로 돈다. 실행기가 문항의 차례 글을 대화로 보내고, 사람 단계에서 멈춰 사람이 로컬 web 에서 카드와 로그인을 마치기를 기다린 뒤, 본인 대화 판정 API(`/api/v1/admin/quality/self-judge`, 로컬 스택만 켬)로 판정한다. 본인 계정의 대화와 데이터는 지우거나 되돌리지 않는다. 이 칸은 모델 사용량을 결과에 남기지 않는다. 판정 규칙은 [품질 묶음](../../../docs/features/admin/agent-quality/design.md) 의 "묶음 파일" 과 "판정" 을 그대로 쓴다.
결과는 `~/.local/share/fos-assistant/regress/<시각>/` 에 `result.json` 과 `report.md` 로 남는다. 칸마다 가장 최근 결과와 비교해 새로 실패한 칸을 맨 위에 보이고, 칸마다 모델, 모델 호출 수, 도구 호출 수, 입력과 출력 토큰, 걸린 시간을 적는다. 답 본문과 토큰은 남기지 않는다.
밤 실행에서 새 실패가 나오거나 실행 자체가 돌지 못하면(스택이 꺼짐, `up` 실패) 원래 checkout 의 `.orch/local-regress/` 에 알림 파일을 쓴다.
밤 실행 예약은 원래 checkout 에서만 한다. 워크트리에서 예약하면 그 워크트리를 지운 뒤 예약이 멈추므로 거절한다. 예약 파일에는 지금 셸에서 찾은 node, docker, java, git 의 PATH 를 넣는다.
평가 사용자의 profile 을 새로 만든 실행(첫 실행이나 `reset-db` 뒤)은 Hermes 가 그 profile 의 MCP 연결을 다시 맞출 때까지(실측 1~2분) 기다린 뒤 돈다. 새 profile 은 Control Plane MCP 키가 들어가기 전에 Hermes 가 plugin 을 다시 읽어 MCP 연결이 빠진 채 남고, 그 사이에 돌면 첫 칸이 도구 없이 끝난다.
고른 시나리오가 없으면 종료 코드 2 로 끝나고, 돌았는데 판정한 문항이 하나도 없는 시나리오는 실패 칸으로 남긴다.

### 시나리오 파일

기능 하나가 `scripts/dev/scenarios/<기능>.json` 파일 하나다. 다른 작업은 파일을 더해 칸을 늘린다.

| 칸 | 뜻 |
| --- | --- |
| `title` | 보고서에 보일 이름 |
| `repeat` | 반복 횟수. 없으면 3. LLM 판단이 드는 칸은 3 이상이다 |
| `intervalMinutes` | 반복 사이에 기다리는 분. 실제 사이트를 거듭 열어 계정이 잠기지 않게 한다. 로그인 칸은 1시간에 3번 안에 들게 둔다 |
| `human` | 사람 단계가 있으면 참. `--with-human` 일 때만 돈다 |
| `humanSteps` | 사람이 할 단계(로그인 값 입력, 2차 인증, 결제 비밀번호). 실행기가 반복마다 이 목록을 보이고 멈춰 기다린다. 사람 계정 시나리오는 `bundle` 로 적고 차례는 `text` 만 쓴다 |
| `paths` | `--changed` 가 이 시나리오를 고르는 경로 앞머리 |
| `bundle` | 품질 묶음 형식 그대로의 묶음. id 는 `local-` 로 시작한다. `up` 이 운영 묶음과 함께 Control Plane 에 넣는다 |
| `useBundle` | `bundle` 대신 운영 묶음 id 를 그대로 돌린다 |
| `disabled` | 아직 돌릴 수 없는 까닭. 있으면 돌리지 않고 보고서에 남긴다 |
| `note` | 판정이 아직 보지 못하는 것처럼 사람에게 남길 말. 실행기는 읽지 않는다 |

칸은 묶음의 문항 하나다. 기대(도구 호출, 카드 상태, 답 판정)는 문항의 `expect` 에 적는다.
