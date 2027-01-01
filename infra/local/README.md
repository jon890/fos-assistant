# 로컬 실제 검증

동작을 바꾸는 PR 은 가짜 Hermes 테스트만으로 열지 않는다. 개발하는 컴퓨터에서 실제 Control Plane, 실제 Hermes(실제 모델 호출), 실제 Chromium 을 띄워 바꾼 흐름의 칸마다 돌려 본 뒤 연다.
사이트 칸은 실제 사이트와 사용자의 실제 계정으로 돈다. 가짜 사이트는 검증 근거로 쓰지 않는다. 구매의 결제 단추부터만 [모의 가게](#모의-가게에서-실제-비서-돌리기)에서 한 확인도 근거로 인정한다. 주문서까지는 실제 사이트로 확인한다.
이 문서는 그 스택을 띄우는 법과 시나리오를 돌리는 법을 갖는다. 여기 적은 포트와 이름은 개발하는 컴퓨터에서만 쓰는 로컬 값이다. 맥을 기준으로 적었고, 리눅스에서 다른 점은 "리눅스에서 띄우기" 가 갖는다.

## 처음 띄우기

맥이나 리눅스에 Docker(Desktop 등 compose 가 되는 런타임), Java 와 Node(버전은 `.tool-versions`), Git, PyYAML 이 있는 `python3` 가 있어야 한다. Control Plane jar 는 저장소의 Gradle wrapper 가 만든다.
저장소의 스크립트는 `.tool-versions` 와 메이저가 같은 JDK 를 찾아(`JAVA_HOME`, mise 와 asdf 설치, PATH, 운영체제의 JDK 자리 순) Gradle 에 `-Dorg.gradle.java.home` 으로 넘긴다. 사용자 전역 Gradle 설정이 다른 Java 를 고정해도 저장소의 Java 로 돌고, 맞는 JDK 가 없으면 Gradle 을 부르지 않고 안내한다. `./gradlew` 를 직접 부를 때는 해당하지 않는다.
PyYAML 은 `hermes/bundle.sh` 가 쓴다. 없으면 `up` 이 맨 앞에서 설치 방법을 알리고 멈춘다(`python3 -m pip install --user pyyaml`, 거절하면 `brew install pyyaml` 이나 `sudo apt install python3-yaml`).

1. 메인 체크아웃 root 에 `.env.local` 을 만들고 mode 600 으로 둔다. 칸은 아래 "사용자 파일" 표에 있다.
2. 저장소 root 에서 `node infra/local/local-stack.ts up` 을 돌린다. 이미지를 처음 만들 때만 오래 걸리고(실측 30분 안팎), 그 뒤에는 몇 분 안에 뜬다.
3. 공용 모델 계정(Codex, Grok)을 연결한다(아래 "모델 계정"). `up` 을 다시 돌리지 않아도 된다.
4. 회귀를 돌린다(아래 "시나리오 돌리기"). Google 로그인 없이 돈다. 화면은 `node infra/local/local-stack.ts open` 으로 연다. Google 로 로그인하려면 Google 칸을 채우고 `http://localhost:47300` 에 `ASSISTANT_FIRST_ADMIN_EMAIL` 의 계정으로 들어간다.
5. Claude 구독을 쓰려면 설정의 "AI 구독" 에 토큰을 넣는다. Claude 범주는 `up` 이 켜 둔다(아래 표).

`up` 은 빈 DB 에서도 실제 모델로 돌 수 있게 아래를 맞춘다. 이미 있는 값은 건드리지 않는다.

| 맞추는 것                     | 값                                                                                                                                                                                                                                                                                           |
| ----------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Hermes root 설정의 `model` 절 | 운영과 같은 `openai-codex` 와 기본 모델. 새 에이전트 profile 은 이 절을 물려받지 않고 설정 틀의 `fos-unselected` 를 쓴다. 단계표가 빈 동안은 다르다([단계표가 빈 동안의 새 에이전트](#단계표가-빈-동안의-새-에이전트))                                                                       |
| 그룹 모델 단계표              | 비었을 때만 Instant, Medium, High 칸을 Codex 모델 하나와 추론 강도 low, medium, high 로 채우고 기본 칸을 Medium 으로 둔다. 쓸 수 있는 공용 계정이 없으면 비워 두고, 로그인하거나 한도가 풀리면 감시가 채운다(아래 "모델 계정")                                                               |
| Claude 범주의 단계표          | 한 번도 정하지 않았을 때만 켜고 운영과 같은 모델로 채운다. Instant 는 `claude-haiku-5-5` high, Medium 은 `claude-sonnet-5-6` medium, High 는 `claude-sonnet-5-6` high 다. 원본은 [`personal-subscription.ts`](model-account/personal-subscription.ts) 의 `CLAUDE_TIERS` 다(아래 "모델 계정") |
| 기본 도구                     | 실행 공간 정책을 설치하고 Control Plane 의 기본 도구 재시도를 켠다. 기동 점검은 이미 켜진 실행 공간 도구를 현재 정책으로 다시 저장한다. 슬롯의 첫 전체 `up` 은 기존 로컬 에이전트에서 빠진 셸 기본 도구도 한 번 복구한다                                                                     |

`up` 은 Control Plane 을 띄우기 전에 같은 MySQL 컨테이너에 평가 DB 와 그 계정을 만들고 접속 값을 넣는다. 새 슬롯도 곧바로 평가를 돌릴 수 있다. 계정에는 운영처럼 표를 지우는 권한을 주지 않아, 평가 DB 의 마이그레이션이 `DROP` 을 쓰면 여기서도 실패한다. `reset-db` 는 평가 DB 도 함께 비운다.

Control Plane 이 뜬 뒤 첫 관리자가 등록될 때까지 기다린다. 관리 API 를 끝내 부르지 못하면 `up` 은 이유를 알리고 멈춘다. 이미 띄운 컨테이너는 계속 실행되며, 실패 원인을 해결한 뒤 `up` 을 다시 돌리면 나머지 준비도 이어진다.

MySQL 컨테이너에는 root 비밀번호(`MYSQL_ROOT_PASSWORD`)만 주고 클라이언트 기본 비밀번호(`MYSQL_PWD`)는 주지 않는다. 주면 빈 볼륨의 첫 초기화에서 공식 이미지의 초기화 스크립트가 root 접속을 거절당해 사용자를 만들지 못한다. 그렇게 첫 초기화가 멈춘 볼륨은 `down` 뒤 볼륨 `fos-local-mysql` 을 지우고 다시 띄운다.

### 사용 금액과 가격표

사용 금액은 models.dev 가격표로 환산한다. 가격표는 Control Plane 이 기동한 뒤 백그라운드에서 받아 슬롯 데이터 자리의 `pricing/models-dev.json` 에 둔다. 손으로 넣을 파일이나 값은 없다. 모든 슬롯이 같은 주소에서 받고 파일은 슬롯마다 따로 둔다.

| 상황                                                 | 동작                                                                                                                       |
| ---------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------- |
| 처음 띄웠다                                          | 받은 파일을 읽은 뒤(받고 나서 최대 1분) 끝난 실행부터 금액이 적힌다. 그 전에 끝난 실행은 금액이 비고 합계에서 0원으로 센다 |
| 인터넷이 없거나 받기에 실패했다                      | 스택은 그대로 뜬다. 받아 둔 파일이 있으면 오래됐어도 계속 쓰고, 없으면 금액만 비운다. 한 시간마다 다시 받는다              |
| 받은 지 하루가 지났거나 Control Plane 을 다시 띄웠다 | 새로 받는다. 내용이 같으면 파일을 바꾸지 않는다                                                                            |

`down`, `up`, `reset-db` 는 이 파일을 남긴다. 하루 한도처럼 금액을 보는 칸을 돌리기 전에는 `logs backend` 에서 "가격표를 새로 받아 바꿨다" 나 "받은 가격표가 지금 것과 같아 그대로 둔다" 줄을 확인한다.

## 리눅스에서 띄우기

명령은 맥과 같다. `up` 이 `docker info` 의 보안 옵션으로 Docker 의 종류를 구분하고 컨테이너의 사용자 번호를 정한다. 사람이 줄 값은 없다. 판단은 [`docker-host.ts`](docker/docker-host.ts) 한곳에 있다.

| 종류            | 호스트 폴더의 주인                                              | 컨테이너의 사용자 번호                                           |
| --------------- | --------------------------------------------------------------- | ---------------------------------------------------------------- |
| 맥              | VM 이 맥 폴더를 공유해 어느 번호로도 맥 계정의 파일로 읽고 쓴다 | Control Plane 과 브라우저는 100, Hermes 는 맥 계정의 번호        |
| 일반 리눅스     | 번호가 호스트와 같다                                            | 모두 호스트 계정의 번호                                          |
| rootless Docker | 호스트 계정이 컨테이너의 0 번으로 보인다                        | 모두 0 번. 컨테이너의 0 번은 호스트의 root 가 아니라 그 계정이다 |

- 비밀값 파일은 어디서나 주인만 읽는다(mode 600). 권한을 넓히지 않고 읽을 컨테이너의 번호를 파일 주인과 맞춘다.
- 번호가 100 이 아니면 브라우저 이미지 위에 번호만 바꾼 이미지를 하나 더 만든다. rootless 에서는 Hermes 이미지도 0 번으로 도는 것을 따로 만든다.
- rootless 에서는 `docker` 명령이 부르는 그 계정의 소켓을 Docker 중계에 붙인다. `DOCKER_HOST` 나 `docker context` 가 그 계정의 unix 소켓을 가리켜야 한다. 시스템 Docker 의 소켓으로 대신하지 않는다.
- rootless 에서 컨테이너의 메모리와 CPU 상한이 걸리려면 cgroup v2 와 systemd 가 있고, 그 계정에 `cpu`, `memory`, `pids` 제어가 위임돼 있어야 한다. `docker info` 끝의 경고로 확인한다.
- `userns-remap` 을 켠 Docker 와, 사용자 번호가 65534 보다 큰 계정의 일반 Docker 는 번호를 맞출 수 없어 까닭을 알리고 멈춘다.
- 화면이 없는 컴퓨터에서는 `open` 대신 `open --file-only` 를 쓴다.

아래는 아직 확인하지 못했다.

- rootless Docker 에서 스택을 띄워 보지 않았다. Hermes, Control Plane, 브라우저가 각각 컨테이너의 0 번으로 0 번 주인의 폴더를 읽고 쓰는 것까지만 확인했다.
- 일반 리눅스에서 `up` 을 처음부터 끝까지 돌려 보지 않았다. 리눅스 폴더를 이미지마다 붙여 파일 주인만 확인했다.
- Langfuse 는 저장소 컨테이너의 사용자 번호가 이미지마다 달라 일반 리눅스와 rootless 에서 뜨지 않을 수 있다.
- 리눅스용 Docker Desktop 에서 사용자 번호가 맞는지 보지 않았다.

## 파일의 자리

| 자리                                | 두는 것                                                                                                                                                            |
| ----------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| 바로 아래                           | 진입점 `local-stack.ts` 와 그 테스트, 이 안내, `compose.yml` 과 `hermes.Dockerfile`                                                                                |
| `claude-code/`                      | Hermes 이미지에 넣는 Claude Code 의 버전                                                                                                                           |
| `model-account/`                    | 공용 모델 계정의 한도를 보고 provider 를 바꾸는 코드와 사용자의 Claude 구독                                                                                        |
| `docker/`                           | Docker 의 종류 판단, 브라우저와 실행 공간의 Docker 중계, 시나리오가 정한 [요청 막기](#요청-막기)                                                                   |
| `langfuse/`                         | 로컬 Langfuse 의 구성과 켜고 끄기                                                                                                                                  |
| `fake-plugins/`, `fake-study-site/` | 회귀 문항이 쓰는 가짜 플러그인과 지어낸 공부방 글(아래 "로컬 가짜 플러그인"). `fake-plugins/` 는 통째로 스택에 복사하므로 둘의 테스트는 `fake-study-site/` 에 둔다 |
| `mock-store/`                       | 실제 쇼핑몰의 주문과 결제를 흉내 내는 모의 가게의 엔진과 자료, 화면, 실제 비서와 돌리는 명령(아래 [모의 가게 열어 보기](#모의-가게-열어-보기))                     |
| `verify/`                           | 검증 회차를 준비하는 명령(연결 기다리기, 사용자 한 명 되돌리기)                                                                                                    |
| `shared/`                           | 진입점과 회귀 실행기가 함께 쓰는 설정, API 호출, 로그인 쿠키, 품질 묶음 읽기                                                                                       |

테스트는 대상 파일 곁에 둔다. 바로 아래에 둘 수 있는 파일은 [`infra-layout.test.ts`](../../test/repo/infra-layout.test.ts) 가 정한다.

## 띄우고 내리기

구성은 [`compose.yml`](compose.yml) 이 갖는다. `local-stack.ts` 는 그 앞의 준비(사용자 파일 칸 검사, 로컬 비밀값, 고정 commit 원본, 대시보드 plugin 묶음, 플러그인 묶음, Control Plane jar)만 하고 compose 를 부른다.

저장소 root에서 `npm --prefix test run local-stack -- status` 로도 같은 명령을 실행한다. 기존 지시서의 `scripts/dev/local-stack.ts` 는 이 진입점으로 넘긴다.

```bash
# cwd: 저장소 root
node infra/local/local-stack.ts up                 # 모두 띄운다. 바뀐 것만 다시 만든다
node infra/local/local-stack.ts up backend         # Control Plane 만 다시 만들어 띄운다(Gradle bootJar 뒤 컨테이너 교체)
node infra/local/local-stack.ts up backend --no-deps # compose 로 Control Plane 만 띄운 뒤 MCP 연결을 확인한다
node infra/local/local-stack.ts compose build web  # 같은 env 파일로 docker compose 를 그대로 부른다
node infra/local/local-stack.ts status
node infra/local/local-stack.ts logs hermes --follow   # mysql, docker-proxy, hermes, backend, web
node infra/local/local-stack.ts down               # 컨테이너만 내린다. 로컬 데이터는 남는다
node infra/local/local-stack.ts reset-db           # Control Plane DB 와 평가 DB, 그것이 만든 profile, profile 키만 비우고 다시 띄운다
```

| 서비스       | 만드는 법                                                                                                                                                                                                                                                                     | 맥에서 여는 주소                                                       |
| ------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------- |
| mysql        | `mysql:8.4`. 데이터는 볼륨 `fos-local-mysql`                                                                                                                                                                                                                                  | 열지 않는다                                                            |
| hermes       | `hermes/tests/hermes_contract.py` 의 상류 버전 이미지에 [`hermes.Dockerfile`](hermes.Dockerfile) 이 Claude Code CLI, Python 패키지, managed 설정, bun 을 더한다. `hermes/bundle.sh` 묶음, 고정 commit 의 provider 플러그인, `connectors/Dockerfile` 의 플러그인 묶음을 붙인다 | 열지 않는다                                                            |
| docker-proxy | [`docker-proxy.ts`](docker/docker-proxy.ts). 사용자 브라우저와 Hermes 실행 공간의 Docker 중계                                                                                                                                                                                 | 열지 않는다                                                            |
| backend      | 맥에서 `./gradlew :app:bootJar` 로 만든 jar 를 Java 컨테이너로 띄운다. 브라우저 컨테이너의 망 주소로 붙어야 해서 같은 망에 둔다                                                                                                                                               | loopback 의 47380 포트(기본 슬롯만 `FOS_LOCAL_BACKEND_PORT` 로 바꾼다) |
| web          | `web/Dockerfile`                                                                                                                                                                                                                                                              | `http://localhost:47300`(기본 슬롯만 `FOS_LOCAL_WEB_PORT` 로 바꾼다)   |

화면만 고칠 때는 web 컨테이너 대신 `web/` 에서 `pnpm dev` 를 띄워도 된다. Control Plane 주소는 위 backend 포트다.
로컬 데이터(Hermes 집, 첨부, 브라우저 프로필, 만든 비밀값, 받은 원본)는 `~/.local/share/fos-assistant/local-stack/` 에 남는다. `down` 뒤 `up` 해도 로그인, 연결, 대화가 그대로다.
테스트 데이터만 비우려면 `reset-db` 를 쓴다. DB 를 지웠다 만들고, Control Plane 이 만든 Hermes profile(관리 표식이 있는 것)과 profile 키를 지운 뒤 다시 띄운다. Hermes root 의 Codex 로그인과 root 설정, 브라우저 프로필은 남긴다. DB 만 비우고 profile 을 남기면 첫 관리자 만들기가 "profile already exists" 로 실패한다.
Codex 로그인까지 처음부터 다시 하려면 `down` 뒤 그 폴더의 `hermes-home/`, `profile-keys/` 와 볼륨 `fos-local-mysql` 을 지운다. 첫 관리자는 빈 DB 에서만 들어간다.

옛 마이그레이션을 기준 스냅샷으로 합친 뒤의 main 은 옛 Flyway 이력이 남은 로컬 DB 로 뜨지 않는다. 이력에 있는 옛 버전의 파일이 없어 Flyway 검증이 멈춘다. 그런 DB 는 `reset-db` 로 비우고 띄운다([ADR-20261216 / migration-baseline](../../backend/docs/adr/ADR-20261216-migration-baseline.md)).

Control Plane 은 local profile(`backend/core/src/main/resources/application-local.yml`)로 뜬다. 로컬 망 안의 주소와 컨테이너 안 경로는 그 파일이, 비밀값과 맥의 경로, 이미지 태그는 compose 의 환경 변수가 갖는다.

### 검증 회차 준비하기

```bash
# cwd: 저장소 root
node infra/local/local-stack.ts --slot a wait-connections --minutes 10
node infra/local/local-stack.ts --slot a up backend --no-reattach
node infra/local/local-stack.ts --slot a reset-user evaluation --keep-connections
```

- `wait-connections` 는 슬롯에 들어온 사람의 연결이 모두 준비될 때까지 기다리고(기본 10분) 연결마다 상태를 한 줄로 낸다. 실패로 멈춘 연결은 기다리지 않고 바로 알린다. 하나라도 준비되지 않았으면 종료 코드가 1 이다. 60초가 지나도 에이전트에 붙어 있지 않으면 붙이기가 실패한 것으로 본다. 화면에서 뗄 수 있는 독립 기능 연결만 「붙지 않음」으로 따로 적고 실패로 세지 않는다. DB 로 일부러 뗀 채 확인할 때는 `wait-connections <연결 id>...` 로 필요한 연결의 이름을 하나 이상 준다. 그러면 그 연결만 보고, 붙어 있지 않으면 실패로 끝난다.
- `up --no-reattach` 는 준비된 연결을 10분마다 기본 비서에 다시 붙이는 예약을 이 슬롯에서만 끈다. 설치가 어긋났는지 보고 다시 설치하는 확인도 같은 예약이라 함께 꺼진다. backend 를 다시 띄우는 `up`(backend 가 딸려 뜨는 `up web` 포함)과 `reset-db` 마다 준다. 회귀 실행이 스스로 부르는 `up backend` 는 주지 않아 다시 켜진다.
- `reset-user <admin|evaluation|메일 주소>` 는 그 사용자의 대화, 기억과 프로필, 할 일과 예약 작업, 알림, 연결과 그 기록을 처음 상태로 되돌리고, 옛 대화의 Hermes session 이 지워질 때까지(보통 1분 안팎) 기다린다. 에이전트, 파일 보관함, 브라우저 로그인, 사용량은 남긴다. 다시 연결하면 준비에 몇 분이 걸리므로 연결이 그대로여도 되는 회차에는 `--keep-connections` 를 준다. 그때는 연결이 만든 정기 작업도 남는다. 이 슬롯의 DB 가 아니거나 그 사용자의 실행이 돌고 있으면 지우지 않고 멈춘다.
- 아침 브리핑과 예약 작업을 확인할 때는 예정 시각을 앞당기거나 기다리지 않고, 설정의 「아침 브리핑」 과 예약 작업 상세의 「지금 실행」 단추를 누른다. 정해 둔 시각과 같은 시작 코드와 권한으로 돈다.

## 셸 실행 공간

`up` 은 [Hermes 실행 공간 정책](../../hermes/README.md#셸-실행-공간)을 슬롯마다 설치한다. Hermes 는 셸, 파일, Python 코드 실행을 슬롯 전용 Docker 망에서 돌린다. 사용자 전용 에이전트는 주인의 작업 폴더를 쓰고, 주인 없는 에이전트는 에이전트 전용 폴더를 쓴다. 원문 첨부는 해당 실행 공간에 읽기 전용으로 붙는다.

Hermes 는 전용 Unix 소켓으로 [Docker 중계](docker/sandbox-proxy.ts)를 부른다. 중계는 지정한 이미지와 망, 작업 폴더와 읽기 전용 마운트만 전달한다. `down` 은 슬롯의 실행 공간 컨테이너와 전용 망을 내리고 작업 파일은 남긴다.

확인할 때는 기본 비서와 일을 맡긴 하위 에이전트의 켜진 도구에서 `terminal`, `file`, `code_execution` 을 확인한다. 대화로 셸을 시켜 작업 폴더에 작은 파일을 만들고 내용을 다시 읽는다. 첨부를 맡긴 경우 하위 에이전트가 그 원문을 작업 폴더로 복사해 읽는지 본다.

기존 에이전트의 셸 기본 도구 복구 결과는 `up` 로그에서 확인한다. 슬롯이 관리하는 Hermes profile 만 대상으로 삼고, 올린 스킬이 비밀값을 요청하면 Control Plane 의 셸 제한을 따른다. 중간에 실패하면 다음 전체 `up` 에서 아직 빠진 도구만 다시 복구한다.

## 슬롯

스택 한 벌이 슬롯 하나다. 어느 명령이든 `--slot <이름>` 을 주면 그 슬롯을 다룬다. worker 마다 슬롯을 따로 띄우면 Control Plane jar 를 바꾸는 작업이 스택 하나를 줄 서서 쓰지 않는다.

```bash
node infra/local/local-stack.ts --slot a up
node scripts/dev/local-regress.ts --slot a --scenario chat-today-date --repeat 3
node infra/local/local-stack.ts --slot a down
node infra/local/local-stack.ts --slot a remove    # 슬롯의 컨테이너, MySQL 볼륨, 데이터 자리, 번호를 지운다
node infra/local/local-stack.ts remove-owned <워크트리 절대 경로>   # 그 워크트리가 주인인 내려간 슬롯을 모두 remove 로 지운다
```

이름을 주지 않았을 때는 명령을 부른 파일이 어느 체크아웃에 있는지로 정한다.

| 파일이 있는 체크아웃   | 이름이 없을 때                                 | 기본 슬롯을 쓰는 법                 |
| ---------------------- | ---------------------------------------------- | ----------------------------------- |
| 메인 체크아웃          | 기본 슬롯을 쓴다                               | 이름 없이 부르거나 `--slot default` |
| git 의 연결된 워크트리 | 요청을 보내기 전에 멈추고 고르는 방법을 알린다 | `--slot default`                    |

- 환경 변수 `FOS_LOCAL_SLOT` 으로도 같은 이름을 준다. `--slot` 이 먼저다. 이름 자리가 비어 있으면(`--slot ""`) 어느 체크아웃에서나 멈춘다.
- [`api.ts`](shared/api.ts) 나 [`config.ts`](shared/config.ts) 를 import 하는 스크립트도 같다. `node <스크립트> --slot a` 처럼 부르면 그 슬롯의 주소와 토큰을 쓴다. 전용 슬롯을 검증하던 스크립트가 이름을 빠뜨려 사용자가 쓰는 기본 슬롯에 예약을 만든 뒤로 이렇게 한다.
- 이 문서에서 `--slot` 이 없는 명령은 메인 체크아웃에서 부르는 꼴이다. 워크트리에서는 `--slot` 을 붙인다.
- `config.ts` 를 불러오는 테스트는 [`test-slot.ts`](shared/test-slot.ts) 를 맨 앞에 import 한다. 빠뜨리면 워크트리에서 테스트가 멈춘다.

| 칸                                | 기본 슬롯                                   | 다른 슬롯(번호 n)                                                                                                       |
| --------------------------------- | ------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------- |
| 번호                              | 0                                           | 처음 쓸 때 비어 있는 가장 작은 번호(1~20)를 잡는다. 번호 표는 `~/.local/share/fos-assistant/local-stack-slots/.claims/` |
| compose 프로젝트, 컨테이너 앞머리 | `fos-local`, `fos-local-`                   | `fos-local-<이름>`, `fos-local-<이름>-`                                                                                 |
| 망, MySQL 볼륨                    | `fos-local`, `fos-local-mysql`              | `fos-local-<이름>`, `fos-local-<이름>-mysql`                                                                            |
| web, Control Plane 포트           | 47300, 47380                                | 47300+n, 47380+n                                                                                                        |
| 데이터 자리                       | `~/.local/share/fos-assistant/local-stack/` | `~/.local/share/fos-assistant/local-stack-slots/<이름>/`                                                                |

- 망 안에서 서로 부르는 이름(`fos-local-backend`, `fos-local-hermes` 등)은 슬롯마다 망 별칭으로 같다. Control Plane local profile 과 Hermes plugin 묶음은 슬롯을 모른다.
- 이미지(Hermes, web, 브라우저, 플러그인 묶음)는 모든 슬롯이 함께 쓴다. 브라우저 이미지는 기본 슬롯의 Control Plane 주소로 만들고, 다른 슬롯은 docker-proxy 가 브라우저 컨테이너를 만들 때 그 슬롯의 주소를 환경 변수로 넣는다. docker-proxy 는 목록과 개별 조작을 자기 망의 컨테이너로 좁혀 다른 슬롯의 브라우저를 고아로 보고 지우지 않는다.
- Google 로그인은 기본 슬롯에서만 된다. OAuth 리디렉션 주소가 기본 슬롯의 web 포트에만 등록돼 있다. 다른 슬롯의 web 은 Google 칸에 자리표시자를 받아 뜨고, 화면은 아래 "로그인된 화면 열기" 로 연다. 사람이 Google 로 로그인해야 할 때만 기본 슬롯을 쓴다.
- `up` 은 슬롯을 띄운 워크트리, 브랜치, 시각을 데이터 자리의 `run/owner.json` 에 적는다. 메인 체크아웃도 워크트리 하나로 본다. 컨테이너가 돌고 있고, 적힌 워크트리가 지금과 다르며 그 폴더가 남아 있으면 누가 쓰는지와 `--slot` 으로 전용 슬롯을 쓰는 법을 알리고 멈춘다. 그 작업이 끝난 것을 확인했을 때만 `up --take-over` 로 이어받는다. `reset-db` 와 `langfuse up|down` 도 DB 를 비우거나 켜짐 표식을 바꾸기 전에 같은 검사를 하고 `--take-over` 를 받는다. `down` 은 주인을 남기고 내린 시각만 더 적는다. 내려간 슬롯은 누구나 다시 띄울 수 있고, 띄우면 주인이 바뀐다. 같은 워크트리의 `up` 은 그대로 된다. 이 검사가 없는 옛 코드의 `up` 은 막지 못한다.
- `down` 과 `remove` 는 `web`, `backend`, `hermes` 를 멈춘 뒤 브라우저와 실행 공간 컨테이너를 지우고 compose 를 내린다. 브라우저가 망에 붙은 채 내리면 망이 남아 번호를 다시 쓰는 슬롯과 대역이 겹친다. 그래도 망이 남으면 붙어 있는 컨테이너 이름을 알리고 실패한다.
- 새 슬롯 번호를 잡을 때 다른 Docker 망이 이미 쓰는 대역의 번호는 건너뛴다. 이미 잡은 번호는 바꾸지 않고, 남은 망도 지우지 않는다.
- 플러그인 묶음이 바뀐 `up` 은 그 슬롯의 실행 공간 컨테이너를 내린다. 다음에 쓸 때 새 설치본을 붙여 다시 만들어진다. 작업 파일은 남는다.
- Codex 로그인은 공용 폴더의 한 벌을 모든 슬롯이 함께 쓴다(아래 "모델 계정").
- 이미지와 jar 빌드는 슬롯끼리 한 번에 하나만 한다. 둘이 함께 만들자 맥 부하가 100 까지 올라 다른 슬롯의 Hermes 가 생존 확인에 답하지 못하고 내려갔다. 잠금은 `~/.local/share/fos-assistant/local-stack-build.lock` 이고, 잡은 프로세스가 죽었으면 다음 빌드가 지우고 잡는다.
- `up` 은 성공한 뒤 쓰지 않는 옛 `fos-local-*` 이미지를 지우고 이름을 알린다. 종류마다 최근 것을 남기고, 남길 수는 `local-stack.ts` 의 `KEPT_IMAGES` 가 갖는다. 아래 이미지는 그 수와 상관없이 남긴다. 지우지 못해도 `up` 은 성공으로 끝난다.
  - 어느 컨테이너든(멈춘 것도) 쓰는 이미지와, 슬롯의 Control Plane 과 docker-proxy 가 나중에 띄울 브라우저, 실행 공간 이미지
  - 최근 6시간 안에 적은 `run/compose.env` 가 가리키는 이미지. `up` 은 이미지가 있는지 보기 전에 이 파일을 적어서, 막 만들어 아직 컨테이너가 없는 이미지도 여기 있다. 파일을 적는 일과 정리는 잠금 `~/.local/share/fos-assistant/local-stack-images.lock` 으로 겹치지 않는다. 이 잠금이 없는 옛 코드의 `up` 은 정리하는 몇 초 사이에 겹칠 수 있고, 그때 이미지가 없다고 실패하면 다시 돌린다
  - 남기는 Hermes 와 브라우저 이미지의 바탕 이미지(`fos-local-hermes-base`, 사용자 번호를 바꾸기 전의 `fos-local-browser`). 컨테이너가 직접 쓰지 않지만, 지우면 그 슬롯의 다음 `up` 이 다시 만든다
- `up` 은 성공한 뒤 Docker 빌드 캐시가 상한을 넘을 때만 오래 쓰지 않은 것부터 상한까지 줄인다. 자세한 것은 아래 "빌드 캐시와 디스크" 가 갖는다.
- 웹 이미지는 내용 값과 빌드 원본 커밋을 함께 넣은 태그로 둔다. 커밋하지 않은 변경이 있으면 커밋은 `null` 로 읽히고 커밋한 이미지와 섞어 쓰지 않는다. 빌드 중에 원본이 바뀌면 그 이미지는 다시 쓸 태그로 남기지 않는다. 웹만 바꿔 띄우는 `up web --no-deps` 는 도는 backend 의 jar 를 만들거나 지우지 않는다.
- jar 는 슬롯의 데이터 자리에 내용 값과 빌드 원본 커밋을 함께 넣은 이름으로 둔다. 커밋하지 않은 변경이 있으면 원본 커밋을 판별할 수 없어 관리자 빌드 조회에서 `null` 을 돌려주고, 커밋한 빌드의 jar 와 섞어 쓰지 않는다. 새 jar 를 둘 때 지난 jar 를 지운다. 이 슬롯의 도는 backend 가 쓰는 jar 는 남긴다. 다른 워크트리가 띄운 backend 가 재시작할 때 그 jar 를 다시 열기 때문이다. `up hermes` 처럼 backend 를 바꾸지 않는 up 은 jar 를 만들지도 지우지도 않는다.
- `up` 은 그 슬롯의 Hermes 컨테이너가 돌지 않으면 Hermes 집에 남은 `gateway.sock` 을 지운다. Hermes 가 비정상으로 끝나 이 항목이 남으면 다음 gateway 가 control listener 를 열지 못해 재시작을 거듭 실패한다. Docker Desktop 의 맥 폴더 마운트에서는 맥 쪽에서도 컨테이너 안에서도 파일이 없어 보이는데 bind 만 `EADDRINUSE` 로 실패하는 유령 항목이 남는다. 그래서 맥 쪽 파일을 지운 뒤, 같은 자리를 붙인 짧은 컨테이너 안에서 Hermes 와 같은 사용자로 그 경로에 `touch` 를 시도하고 `rm -f` 한다(2026-12-15 실측으로 풀린 방법).
- 띄울 서비스에 Hermes 가 들고 돌고 있는 Hermes 가 unhealthy 면 `up` 은 Hermes 를 먼저 멈추고 위처럼 소켓을 지운 뒤 띄운다. 컨테이너 안에서 gateway 만 끝나면(메모리 부족에 따른 감시 종료 등) 소켓이 남아, 다시 뜬 gateway 가 `gateway session bootstrap control listener unavailable` 로 실패했다. 그 컨테이너를 다시 만들어도 같은 소켓 때문에 실패했다(2026-12-16 실측). `status` 는 Hermes 가 unhealthy 면 이 까닭을 함께 알린다. 둘 다 저장된 상태가 healthy 면 같은 검사를 그 자리에서 다시 돌려, 상태 검사의 다음 차례를 기다리지 않고 고장을 안다.
- 기본 슬롯이 아닌 슬롯의 web 은 로그인 쿠키 이름 앞머리(`AUTH_COOKIE_PREFIX`)를 슬롯 이름으로 받는다. 쿠키는 포트를 가리지 않아 슬롯끼리 localhost 의 쿠키를 덮고, 슬롯마다 비밀값이 달라 덮인 슬롯이 쿠키를 풀지 못했다(2026-12-16 실측). 기본 슬롯과 운영은 Auth.js 기본 이름을 그대로 쓴다.
- `up` 은 compose 전에 이미 있는 에이전트 profile 마다 `plugins/fos-ctx` 를 지금 브랜치의 설치 묶음과 맞춘다. profile 은 만들 때만 plugin 을 받아, 다른 브랜치가 쓰던 슬롯을 다시 쓰면 옛 파일이 남고 플러그인의 정책 hook 확인이 거짓이 되어 제안이 열리지 않는다. 덮어쓴 profile 이 있는데 compose 가 Hermes 를 그대로 두었으면 Hermes 를 한 번 다시 띄운다. 기본 슬롯도 같다.
- `up` 이 Hermes 를 띄웠거나 Control Plane 을 다시 만들었으면, 끝에 에이전트 profile 마다 `logs/agent.log` 에서 Control Plane MCP(`fos-assistant`)가 붙을 때까지 기다린다(단계마다 5분, Hermes 를 다시 띄우면 최대 약 10분). Hermes 는 Control Plane 보다 먼저 떠야 해서 처음 연결이 실패하면 다시 연결을 요청받을 때까지 쉬고 스스로 붙지 않는다. 그래서 쉬는 profile 이 보이면 Hermes 를 한 번 다시 띄우고, 그래도 안 붙거나 상한을 넘으면 그 profile 이름과 볼 곳을 알리고 멈춘다. 이 확인 때문에 `up hermes` 처럼 Hermes 만 다시 만드는 up 도 Control Plane 이 떠 있지 않으면 MCP 가 붙지 않아 실패로 끝난다. 그때는 `up` 으로 Control Plane 까지 띄운다. 2026-12-15 에 슬롯 평가 profile 이 이렇게 쉬어 회귀가 8분을 기다렸고, 기본 슬롯은 사람이 Hermes 를 다시 띄워야 했다.
- Control Plane 의 도구 설명이나 인자를 바꾸고 `up backend` 로 backend 만 다시 띄우면, Hermes 는 다시 연결했더라도 다음 keepalive(최대 3분 남짓)나 첫 도구 호출 때 새 정의를 받는다([도구 정의의 갱신](../../hermes/docs/contract/mcp-connectors.md#도구-정의의-갱신)). 바꾼 정의를 바로 검증하려면 backend 로그에서 "목록을 다시 읽으라고 알린다" 줄을 확인한 뒤 대화를 시작한다.

메모리 32GB 맥에서 한 슬롯이 쓰는 메모리와 함께 띄울 수 있는 슬롯 수는 "슬롯 메모리 실측" 이 갖는다.

### 끝난 작업의 슬롯 지우기

`remove-owned` 는 받은 워크트리가 주인인 슬롯을 MySQL 볼륨과 데이터까지 지우고, 끝에 아래 "빌드 캐시와 디스크" 의 상한을 본다. orch 가 워크트리를 정리한 뒤 핸들러가 부르고, 사람이 직접 불러도 된다. 경로는 여러 개를 줄 수 있다. 핸들러는 지운 워크트리가 아니라 메인 체크아웃의 명령을 부른다.

```bash
# cwd: 메인 체크아웃 root
node infra/local/local-stack.ts --slot default remove-owned <워크트리 절대 경로>...
```

- 주인은 `run/owner.json` 의 워크트리다. 이 경로와 받은 경로에서 심볼릭 링크를 푼 절대 경로가 똑같을 때만 같은 워크트리로 본다. 워크트리가 이미 지워졌으면 남아 있는 상위 폴더까지 푼다. 상대 경로와 `..` 이 든 경로는 받지 않는다.
- 아래 슬롯은 지우지 않고 이름과 까닭을 알린다.
  - 기본 슬롯
  - 도는 컨테이너가 있는 슬롯. compose 밖의 브라우저와 실행 공간도 본다
  - 주인을 확인하지 못한 슬롯. `down` 이 표시를 지우던 때에 내린 슬롯도 여기 든다. 쓰지 않는 것을 확인했으면 `--slot <이름> remove` 로 지운다
  - 다른 워크트리가 주인이거나 이어받은 슬롯
  - 어느 슬롯이든 띄우는 중인 `up` 이 있을 때의 슬롯. 첫 빌드 동안에는 컨테이너가 없어 도는지 알 수 없다. `up` 이 끝난 뒤 다시 부른다
- `remove-owned` 둘이 겹치면 뒤의 것이 앞의 것이 끝나기를 기다린다.
- 지우는 동안 같은 슬롯을 띄우려고 기다리던 `up` 과 `reset-db` 는 슬롯이 지워졌다고 알리고 멈춘다. 다시 실행하면 번호를 새로 잡는다.
- 한 슬롯을 지우지 못해도 까닭을 알리고 다음 슬롯을 본다. 인자가 틀렸을 때만 실패로 끝난다.

### 빌드 캐시와 디스크

빌드 캐시의 상한은 20GB 다. 셸 값 `FOS_LOCAL_BUILD_CACHE_GB` 에 1 이상의 숫자(GB)를 주면 바뀐다.

```bash
# cwd: 저장소 root
FOS_LOCAL_BUILD_CACHE_GB=40 node infra/local/local-stack.ts up
```

- 캐시는 같은 Docker 를 쓰는 다른 저장소와 나눠 쓴다. 상한은 모두 합한 크기이고, 다른 저장소의 캐시도 오래 쓰지 않았으면 지워진다. 지워진 캐시는 다음 빌드가 다시 만든다.
- 크기는 `docker system df` 의 `Build Cache` 줄에서 `RECLAIMABLE` 칸으로 본다. `SIZE` 칸에는 이미지와 나눠 쓰는 캐시도 들어 있다. 그것은 이미지를 지워야 줄어든다.
- `up` 과 `remove-owned` 가 본다. 다른 슬롯이 이미지나 jar 를 빌드하는 중이면 건너뛰고 다음 `up` 이 다시 본다. 줄이는 동안(길어도 3분)에는 다른 슬롯의 빌드가 기다린다.
- 정리가 실패하거나 시간 상한을 넘으면 한 줄로 알리고 `up` 은 성공으로 끝난다.

캐시와 이미지를 지워도 Colima 의 디스크 파일은 맥에서 바로 작아지지 않는다. `up` 은 이것을 회수하지 않는다. Colima 는 켜질 때 비운 자리를 스스로 돌려준다. 켜 둔 채 돌려받으려면 사람이 아래를 돌린다([Colima FAQ](https://github.com/abiosoft/colima/blob/main/docs/FAQ.md)).

```bash
colima ssh -- sudo fstrim -av   # VM 안에서 비운 자리를 맥의 디스크 파일에 돌려준다
```

- 컨테이너와 볼륨은 지우지 않는다. Colima 를 다시 켜는 방법은 도는 컨테이너를 모두 멈춘다. profile 을 나눠 쓰면 `colima ssh --profile <이름> -- sudo fstrim -av` 로 그 VM 에 돌린다.
- 줄었는지는 디스크 파일의 겉보기 크기(`ls -l`)가 아니라 실제로 차지한 크기(`du -h`)로 본다.
- `colima delete` 는 회수 방법으로 쓰지 않는다. VM 을 지우는 명령이고, `--data` 를 주거나 데이터 디스크를 나누지 않던 옛 VM 이면 로컬 DB 볼륨까지 지워진다.

### 쉬는 슬롯과 상태 검사

쓰지 않는 슬롯은 `down` 으로 멈추고, 다시 쓸 때 `up` 한다. DB, 로그인, 대화는 남는다.
슬롯은 저절로 멈추지 않는다. 화면 접속과 API 호출, 컨테이너 안에서 직접 돌린 명령을 모두 담은 기록이 없어, 아무도 쓰지 않는다고 확정할 수 없다.

상태 검사는 한 번마다 컨테이너 안에 새 프로세스를 띄워, 떠 있기만 한 슬롯도 CPU 를 쓴다. 그래서 `compose.yml` 은 켜질 때(`start_period` 동안 healthy 가 되기 전)만 `start_interval` 로 자주 검사하고, healthy 가 된 뒤에는 60초마다 검사한다.
`retries` 는 60초 주기를 기준으로 정한 값이다. 주기를 바꾸면 함께 바꾼다.
`start_interval` 은 Docker Engine 25 이상에서 된다.
브라우저 컨테이너의 검사 주기는 운영과 함께 쓰는 `browser/Dockerfile` 이 갖는다.

### 로그인된 화면 열기

```bash
node infra/local/local-stack.ts --slot a open /            # 첫 관리자로 로그인한 브라우저 창을 연다. 창을 닫으면 끝난다
node infra/local/local-stack.ts --slot a open --file-only  # 창 없이 Playwright storageState 파일만 만든다
```

`ASSISTANT_FIRST_ADMIN_EMAIL` 의 세션 쿠키를 그 슬롯의 비밀값으로 만든다. web 의존성(`pnpm --dir web install --frozen-lockfile`)이 있어야 한다.
창을 띄우는 `open` 은 Chromium 도 있어야 한다. 없으면 `pnpm --dir web exec playwright install chromium` 으로 받는다.
파일은 슬롯 데이터 자리의 `run/web-session.json` 이고 소유자만 읽으며 `down` 이 지운다.
그 슬롯의 `http://localhost:<web 포트>` 만 연다. 운영 주소와 다른 주소는 거절한다.

### 슬롯 메모리 실측

2026-12-15 메모리 32GB 맥에서 잰 값이다. 컨테이너는 맥 메모리가 아니라 Docker VM 의 메모리 한도 안에서 돈다. 이 맥의 VM 한도는 7.7GiB 였다.

| 서비스            | 한 슬롯이 쓴 메모리                                                                                  |
| ----------------- | ---------------------------------------------------------------------------------------------------- |
| backend           | 0.9~1.2GiB                                                                                           |
| hermes            | 0.4~0.7GiB(대기), 대화를 돌리면 0.8GiB 안팎                                                          |
| mysql             | 0.1~0.5GiB                                                                                           |
| web, docker-proxy | 0.1GiB 안팎                                                                                          |
| 합계              | 대기 2.2GiB 안팎, 대화를 돌리면 2.5GiB 안팎. 브라우저 칸을 돌리면 브라우저 컨테이너 하나마다 더 든다 |

VM 한도가 7.7GiB 면 동시에 띄울 슬롯은 기본 슬롯을 포함해 2개까지다. 세 슬롯을 띄워 둘에서 대화를 돌리자 VM 의 남은 메모리가 270MiB 까지 떨어지고 Hermes 가 응답을 멈췄다.
그래서 `up` 은 아직 뜨지 않은 슬롯을 띄우기 전에 Docker 메모리(맥에서는 VM 메모리)에서 켜진 슬롯(한 벌에 적어도 3GiB)과 그 밖의 컨테이너가 쓰는 만큼을 빼고, 3GiB 가 남지 않으면 까닭과 켜져 있는 목록을 알리고 멈춘다. 목록에는 슬롯마다 쓰는 메모리와 비서가 사람이나 평가의 요청을 마지막으로 받은 때가 있어 쉬는 슬롯을 고를 수 있다. 화면만 열어 본 것은 세지 않고, 슬롯을 스스로 내리지도 않는다. 이미 켜진 슬롯은 막지 않고, 꼭 띄워야 하면 `FOS_LOCAL_IGNORE_MEMORY=1` 을 준다.
함께 띄워도 확인부터 컨테이너가 뜰 때까지 슬롯끼리 한 번에 하나만 하고(잠금 `~/.local/share/fos-assistant/local-stack-start.lock`), 띄우다 죽은 프로세스의 잠금은 다음 `up` 이 푼다. 내려간 슬롯의 `reset-db` 도 같다.
슬롯을 더 띄우려면 Docker 설정에서 VM 메모리를 올린다. 맥 32GB 에서 VM 을 20GiB 로 두면 다른 컨테이너가 없을 때 6개다.
리눅스에서는 Docker 전체 메모리와 계정의 cgroup 메모리 상한 가운데 작은 값으로 센다.

컨테이너마다 메모리 상한(`mem_limit`)을 둔다. 한 컨테이너가 넘치면 VM 전체가 모자라 다른 슬롯의 Hermes 와 Control Plane 까지 멈추지 않고, 넘친 그 컨테이너만 멈추게 하려는 것이다.
상한은 2026-12-16 에 두 슬롯을 띄워 잰 최고 사용량(cgroup `memory.peak`)에 여유를 더해 정했다.

| 서비스       | 잰 최고 사용량                 | 상한                            |
| ------------ | ------------------------------ | ------------------------------- |
| backend      | 1.26~1.32GiB(뜬 뒤 30분 안팎)  | 1792MiB. 힙은 그 60%(약 1GiB)다 |
| hermes       | 0.40~0.87GiB(3시간, 대화 포함) | 1280MiB                         |
| mysql        | 0.51~0.72GiB                   | 896MiB                          |
| web          | 0.08~0.17GiB                   | 384MiB                          |
| docker-proxy | 0.1GiB 안팎                    | 192MiB                          |

상한이 없을 때 backend 는 `-XX:MaxRAMPercentage=70` 이 VM 메모리를 기준으로 잡혀 힙 최대가 슬롯마다 5.4GiB 였다. 두 슬롯이면 힙만으로 VM 을 넘을 수 있었다.
2026-12-16 에 두 슬롯과 브라우저 컨테이너, 무거운 검사가 함께 돌 때 VM 의 남은 메모리가 322MiB 까지 떨어졌다. 두 슬롯의 Hermes 가 다시 시작됐고, 기본 슬롯의 backend 도 다시 시작됐다.
브라우저 컨테이너는 Control Plane 설정 `assistant.browser.memory-mb`(기본 2048MiB)가 상한을 준다. 같은 VM 에 다른 저장소의 컨테이너가 떠 있으면 그만큼 덜 남는다.

## Langfuse

모델 호출마다 보낸 지시문, 입력과 출력 토큰, 걸린 시간을 보려고 자체 호스팅 Langfuse 를 붙일 수 있다. 기본은 꺼져 있다. Langfuse 는 기본 슬롯의 망과 이름에 붙으므로 기본 슬롯만 쓴다. 다른 슬롯에서 `langfuse` 를 부르면 멈춘다.

```bash
# cwd: 저장소 root
node infra/local/local-stack.ts langfuse up      # Langfuse 를 띄우고 Hermes 에 plugin 을 켠다. 켜짐은 다음 up 에도 이어진다
node infra/local/local-stack.ts langfuse status  # 켜짐과 컨테이너별 메모리
node infra/local/local-stack.ts langfuse down    # Hermes 의 plugin 을 끄고 Langfuse 를 내린다. 기록은 남는다
```

- 화면은 `http://localhost:47330` 이다(`FOS_LOCAL_LANGFUSE_PORT` 로 바꾼다). 로그인 주소와 비밀번호는 데이터 자리의 `langfuse/login.txt` 를 열어 본다. 스크립트는 출력하지 않는다.
- 구성은 [`langfuse.yml`](langfuse/langfuse.yml) 이 갖는다. 공식 docker compose 에서 화면, worker, Postgres, ClickHouse, Redis, MinIO 만 남겼다.
- 켜면 Hermes 이미지에 든 Langfuse SDK 와 Hermes 카탈로그의 Langfuse plugin 을 쓴다. 고정한 plugin 원본과 SDK 버전은 [`langfuse.ts`](langfuse/langfuse.ts) 가 갖는다.
  - 키는 [`langfuse-hermes.yml`](langfuse/langfuse-hermes.yml) 이 Hermes 의 관리자 고정 env 로 붙여 모든 profile 이 같은 프로젝트로 보낸다.
  - 이미 있는 에이전트 profile 은 `local-stack.ts` 가, 새로 만들 profile 은 고친 설치 묶음의 설정 틀이 plugin 을 켠다. 판정 전용 profile 은 켜지 않는다.
  - 켜고 끄면 Hermes 를 다시 만든다. 다시 띄운 뒤에는 위 "슬롯" 의 MCP 확인이 profile 마다 Control Plane 도구가 붙었는지 본다.
- plugin 은 지시문(system, developer)과 대화 메시지, 도구 호출, 토큰(캐시 읽기와 추론 토큰 포함), 시간을 남긴다. 모델에 보낸 도구 정의(도구 설명)는 남기지 않는다. 지시문 크기는 각 호출의 metadata 의 `system_prompt_chars` 로 본다.
- Codex 처럼 지시문을 developer 메시지로도 보내는 provider 는 화면에 System 이 두 번 보인다. plugin 이 지시문을 앞에 한 번 더 붙여 보이는 것이고, 모델에 두 번 보내는 것은 아니다.

데이터는 맥 밖으로 나가지 않는다.

- 기록과 비밀값은 데이터 자리의 `langfuse/` 아래에만 둔다. 화면만 127.0.0.1 에 연다.
- worker 와 저장소 컨테이너는 바깥 연결이 없는 내부 망에만 둔다. 화면 컨테이너만 Hermes 가 기록을 보내도록 로컬 스택 망에도 붙는다.
- 바깥으로 나가는 전송 설정을 모두 끈다. Langfuse 사용 통계(`TELEMETRY_ENABLED`), Next.js 사용 통계(`NEXT_TELEMETRY_DISABLED`), 이미지에 든 Datadog 추적기(`DD_TRACE_ENABLED` 등), 오류 보고(`SENTRY_DSN`), 화면 사용 분석(`NEXT_PUBLIC_POSTHOG_KEY`)이다. 띄운 컨테이너에서 이 이름들이 꺼짐이나 빈 값인 것을 확인했다(2026-12-15).
- Hermes 의 plugin 은 `langfuse.ts` 가 정한 로컬 주소로만 보낸다.

메모리는 6개 컨테이너 합계 약 2.5GiB 다(2026-12-15 실측, 대화 몇 번 뒤). ClickHouse 와 화면이 각각 1GiB 안팎이다. 쓰지 않을 때는 `langfuse down` 으로 내린다.

## 사용자 파일

메인 체크아웃 root 의 `.env.local` 에 사람이 값을 넣는다. `.gitignore` 에 있어 커밋되지 않는다. 워크트리에서 돌려도 메인 체크아웃의 파일을 읽는다(`FOS_LOCAL_ENV` 로 바꾼다). 스크립트는 칸이 있는지만 보고 값을 출력하지 않는다. `ASSISTANT_FIRST_ADMIN_EMAIL` 이 비었으면 칸 이름만 알리고 멈춘다.
Google 칸은 비어도 뜬다. 그때는 로컬 web 의 Google 로그인만 꺼졌다고 경고한다. 회귀 실행은 로컬 비밀값으로 관리자 토큰을 만들어 로그인 없이 돈다.
파일을 그룹이나 다른 사람이 읽을 수 있으면(mode 600 이 아니면) 멈춘다.

| 칸                                     | 뜻                                                                                                                                                               |
| -------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `AUTH_GOOGLE_ID`, `AUTH_GOOGLE_SECRET` | 고를 수 있다. Google OAuth 웹 클라이언트이고, 로컬 web 에 로그인할 때만 쓴다. 승인된 리디렉션 URI 에 `http://localhost:47300/api/auth/callback/google` 을 넣는다 |
| `ASSISTANT_FIRST_ADMIN_EMAIL`          | 반드시 채운다. 로컬 첫 관리자이자 회귀 실행이 관리자 토큰을 만드는 계정                                                                                          |

## 모델 계정

운영과 같은 길로 넣는다. Hermes 컨테이너 환경에 모델 자격 증명(`ANTHROPIC_*`, `CLAUDE_*`)을 두지 않고, 다른 곳의 로그인 파일을 복사하거나 붙이지 않는다. 예외는 아래 "Claude 구독 토큰을 나눠 쓰는 예외" 하나다.
운영 저장소에만 있는 조정(운영 이미지의 기능 목록, 부팅 패치, 운영 전용 plugin)은 넣지 않았다. 그 차이로 운영과 다르게 도는 것이 보이면 운영 저장소에 확인한다.

- Codex(가족 공용): Hermes root 의 공용 provider `openai-codex` 에 기기 코드로 한 번 로그인한다. 로그인 파일(`auth.json`)과 잠금 파일(`auth.lock`)은 기본 슬롯 Hermes 집 아래 공용 폴더 `codex-auth/` 에 한 벌만 있고, 모든 슬롯 Hermes 집의 같은 이름 파일은 `codex-auth/` 를 가리키는 상대 링크다. 다른 슬롯의 compose 는 그 폴더만 자기 Hermes 집의 같은 자리에 붙인다. 기본 슬롯은 Hermes 집을 통째로 붙이므로 이 마운트가 없는 옛 브랜치의 compose 로 Hermes 를 다시 만들어도 링크가 풀린다. 파일을 복사하면 한쪽이 갱신 토큰을 바꿀 때 다른 쪽이 끊긴다. 링크로 한 파일을 쓰면 Hermes 가 링크를 따라 원래 자리에 저장하고, 같은 `auth.lock` 의 잠금으로 컨테이너끼리 갱신이 줄을 선다(2026-12-15 실측: 한 컨테이너가 잠근 동안 다른 컨테이너는 기다렸다가 잡았고, 저장 뒤에도 링크가 남았다).
  - 기본 슬롯은 Hermes 를 다시 만드는 `up`(서비스를 주지 않거나 hermes 를 준 `up`) 때 자기 `auth.json` 을 공용 폴더로 옮기고 링크로 바꾼다. 복사하지 않는다.
  - 다른 슬롯은 새로 로그인하지 않는다. 공용 폴더에 로그인이 없으면 멈추고 기본 슬롯을 한 번 `up` 하라고 알린다.

  ```bash
  node infra/local/local-stack.ts login codex
  ```

- Grok(공용, Codex 한도 때 쓴다): Codex 와 같은 자리에 기기 코드로 한 번 로그인한다. 같은 `auth.json` 에 들어가 모든 슬롯이 함께 쓴다. 맥의 Grok CLI 로그인은 복사하지 않는다.

  ```bash
  node infra/local/local-stack.ts login grok
  ```

- Claude 구독(사용자마다): 맥에서 `claude setup-token` 으로 로컬용 토큰을 새로 만들어 기본 슬롯 web 설정의 "AI 구독" 에 넣는다. 한 번도 정하지 않은 Claude 범주는 `up` 이나 감시가 켜고 단계를 채운다. 관리자 화면에서 정한 값은 다시 덮지 않는다. Control Plane 이 그 사용자의 비공개 에이전트 profile 에 넣는다([Claude 구독](../../docs/features/admin/claude-subscription/README.md)).
  - 화면과 결제 내역 판정은 이 범주의 Instant 를 쓴다. 운영과 다른 모델이면 로컬에서 통과한 판정이 운영에서 틀릴 수 있어 이름을 고정한다.
  - 슬롯에 설치한 Claude Code 의 모델 목록에 그 이름이 없으면 다른 모델로 채우지 않는다. `up` 은 스택을 띄운 뒤 까닭을 알리며 실패로 끝나고, 회귀 실행은 돌기 전에 멈춘다. `up` 이 끝날 때까지 목록을 읽지 못했으면 감시가 다음 주기에 다시 보고, 까닭은 `status` 와 데이터 자리의 `logs/provider-route.log` 에 남긴다.

### 한도에 걸리거나 쉬게 하면 다른 provider 로 바꾼다

**이 전환은 로컬 슬롯에만 있다.** 운영 제품은 한도에 걸려도 다른 과금 경로로 넘어가지 않는다([Claude 구독](../../docs/features/admin/claude-subscription/README.md)). Control Plane 과 Hermes 묶음은 이 전환을 모른다.

`up` 이 슬롯마다 감시 프로세스 하나를 띄운다. 감시는 15초마다 공용 `auth.json` 에서 Hermes 가 적은 한도 기록과 풀리는 시각을 읽는다. 모델을 부르거나 사람에게 묻지 않는다.

| 상황                         | 하는 일                                                                                                                                                |
| ---------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------ |
| 쓰던 provider 가 한도에 걸림 | 로그인이 있고 한도가 남은 다음 provider 로 바꾼다. 차례와 모델은 [`provider-route.ts`](model-account/provider-route.ts) 의 `LOCAL_PROVIDERS` 가 갖는다 |
| 한도가 풀림                  | 바꾸기 전 모델로 되돌린다. 그 사이 사람이 고친 값은 두고, 이 전환이 쓴 값만 되돌린다                                                                   |
| 사람이 쉬게 함               | 한도가 남아 있어도 다음 provider 로 바꾼다(아래 "공용 계정 쉬게 하기")                                                                                 |
| 쓸 수 있는 provider 가 없음  | 아무것도 바꾸지 않고 어느 `login` 을 돌려야 하는지 알린다                                                                                              |

| 모델을 부르는 길                                           | 모델을 정하는 곳                         | 전환                                                                                                  |
| ---------------------------------------------------------- | ---------------------------------------- | ----------------------------------------------------------------------------------------------------- |
| 대화, 로그인 화면과 답 중 글의 판단 실행, 평가 사용자 실행 | 그룹 모델 단계표                         | 바꾼다                                                                                                |
| 모델을 정하지 않은 실행, 제목과 압축 같은 보조 호출        | Hermes root 와 profile 설정의 `model` 절 | 바꾼다. 새 profile 의 기본 제공자 `fos-unselected` 는 아래 "단계표가 빈 동안의 새 에이전트" 를 따른다 |
| `local-regress.ts --provider` 로 고정한 실행               | 명령 인자                                | 바꾸지 않는다. 그 provider 를 쓸 수 없으면 돌기 전에 멈춘다                                           |
| Claude 를 고른 대화                                        | 그 사용자의 구독                         | 바꾸지 않는다                                                                                         |

#### 단계표가 빈 동안의 새 에이전트

단계표가 모두 비면 Control Plane 은 에이전트 profile 의 기본 모델을 보내고, 그 자리가 `fos-unselected` 면 실행을 `MODEL_NOT_CONFIGURED` 로 거절한다. 로컬에서는 모델이 목록에 없어 저장이 거절됐을 때와 Claude 구독으로 도는 동안 단계표가 빈다.

- 그동안 감시는 `fos-unselected` 인 profile 과, 새 profile 이 받는 설정 틀(Hermes 집에 설치한 `dashboard-profile-api` 묶음의 `default-config.yaml.template`)의 `model` 절을 지금 쓰는 provider 로 바꾼다. 새 에이전트는 다음 주기를 기다리지 않고 그 모델로 시작한다. 저장소의 틀은 바꾸지 않는다.
- 이미 있는 profile 은 Claude 토큰이 있을 때만 Claude 로 바꾼다. 틀은 토큰과 상관없이 바꾸므로, 구독으로 도는 동안 만든 에이전트 가운데 주인의 토큰이 없는 것은 Claude 실행에서 실패한다.
- 단계표가 채워지면 틀과 profile 을 `fos-unselected` 로 되돌린다.
- `up` 은 묶음을 새로 두므로 틀이 원래 값으로 돌아간다. `up` 끝의 맞추기나 감시의 다음 주기가 다시 바꾼다.

#### 공용 계정 쉬게 하기

공용 계정의 한도를 다른 용도로 남기려면 그 provider 를 쉬게 한다. 비서 확인을 Codex 없이 Claude 로 돌릴 때 쓴다(사용자 결정 2026-12-22).

```bash
node infra/local/local-stack.ts rest codex grok    # 둘 다 쉬게 해 Claude 구독으로 돈다
node infra/local/local-stack.ts rest codex         # Codex 만 쉬게 해 Grok 으로 간다
node infra/local/local-stack.ts resume codex grok  # 다시 쓴다
```

- 설정은 모든 슬롯이 함께 읽는다(`~/.local/share/fos-assistant/local-stack-rest.json`). `status` 가 쉬는 provider 와 쉬게 한 시각을 보인다.
- 떠 있는 슬롯은 감시의 다음 주기에 바뀐다. `rest`, `resume` 은 슬롯마다 언제 바뀌는지 알린다.
- **감시는 그 슬롯을 `up` 한 체크아웃의 코드로 돈다.** 이 설정이 없던 코드의 감시는 설정을 읽지 않고 Codex 를 계속 쓴다. `rest` 와 `status` 가 알려 주며, 이 설정이 든 체크아웃에서 그 슬롯을 `up` 해야 한다. 옛 체크아웃의 `up` 이나 회귀 실행은 옛 감시를 다시 띄운다.
- 갈 곳이 없으면(쉬게 했고 Claude 토큰도 없음) 쉬게 한 provider 로 되돌리지 않고 안내를 남긴다. 단계표와 설정은 바꿀 곳이 없어 Codex 그대로라 화면에서 보낸 대화는 Codex 를 부를 수 있다. 그래서 `up` 은 스택을 띄운 뒤 실패로 끝나고 회귀 실행은 돌기 전에 멈춘다. 기본 슬롯 web 의 "AI 구독" 에 토큰을 넣으면 풀린다.
- 쉬게 함을 단계표와 설정에 맞추지 못했을 때도 `up` 과 회귀 실행이 멈춘다. 까닭은 데이터 자리의 `logs/provider-route.log` 를 본다.
- **쉬게 해도 Codex 를 부를 수 있는 길이 남는다.** 쉬게 하기 전부터 있던 에이전트 가운데 토큰을 받지 못하는 것은 Claude 로 바꾸지 않으므로, profile 설정의 `model` 절(Codex)로 돈다. Codex 만 쉬게 했고 Grok 이 쓸 수 있으면 Grok 으로 간다. Codex 를 전혀 쓰지 않아야 하는 확인은 주인의 토큰이 있는 에이전트로 한다.
- Codex 와 Grok 을 모두 쉬게 해 Claude 로 도는 동안 새로 만든 에이전트는 Claude 설정으로 시작한다. 주인의 토큰이 없으면 쓸 수 있는 공용 계정이 생길 때까지 실행이 실패한다(위 "단계표가 빈 동안의 새 에이전트").
- 판정 전용 profile 은 토큰을 받아 Claude 로 돈다. 감시가 돌기 전에 새로 만든 판정 profile 은 다음 주기에 토큰을 받는다.

#### Claude 구독 토큰을 나눠 쓰는 예외

공용 계정이 모두 막히거나 쉬고 있고 사용자가 기본 슬롯에 넣은 Claude 토큰이 있으면, 로컬의 판단 실행과 품질 평가도 그 구독으로 돈다(사용자 결정 2026-12-20). 기본 모델은 슬롯에 설치된 Claude Code 의 목록에 있는 Sonnet 이다. 목록을 아직 읽지 못했으면 별칭 `sonnet` 으로 돈다.
제품은 개인 구독을 본인 대화에만 쓰고 공용 모델에서 뺀다. 그대로 두면 Codex 한도 동안 로컬 실제 검증의 대부분인 판단과 평가가 멈추고, Google 로그인이 안 되는 다른 슬롯에는 토큰을 넣을 화면도 없다. 그래서 이 맥의 로컬 슬롯 안에서만 예외로 한다. 맥 밖에서는 아래 "GitHub Actions 에서 한 번 돌리기" 의 실행만 같은 예외에 넣는다(사용자 결정 2026-12-25, main 에서 저절로 도는 것은 2026-12-28).

- 감시가 기본 슬롯의 `local-admin` profile 에서 토큰을 읽어, 각 슬롯의 관리자와 평가 사용자에게는 "AI 구독" API 로, 주인이 없는 판정 전용 profile 에는 대시보드 plugin 경로로 넣는다. 평가 사용자는 준비된 뒤에만 넣는다. 먼저 평가용 토큰으로 부르면 기본 비서 없는 사용자가 만들어진다. 갱신 토큰이 없는 값이라 나눠 써도 한쪽이 다른 쪽을 끊지 않는다.
- 공용 단계에는 개인 구독을 저장할 수 없으므로 단계표를 비우고 Hermes 설정의 기본 모델을 Claude 로 바꾼다. 공용 계정이 풀리거나 `resume` 하면 단계, 강도, 기본 모델을 모두 되돌린다.
- 이미 있는 에이전트가 토큰을 받지 못했으면 Claude 로 바꾸지 않는다. 구독으로 도는 동안 새로 만드는 에이전트는 토큰과 상관없이 Claude 설정으로 시작한다(위 "단계표가 빈 동안의 새 에이전트"). 주인의 토큰이 없는 에이전트는 공용 계정이 풀릴 때까지 실패한다(쉬게 한 때는 위 "공용 계정 쉬게 하기"). Hermes root 가 Claude 인 동안 옛 버전으로 만든 에이전트는 그 설정을 물려받았고, 쓸 수 있는 공용 계정이 생긴 주기에 그 모델로 돌아온다. 로그인이 없거나 막힌 모델로는 돌리지 않는다. 토큰이 몇 초 뒤에 오는 새 에이전트의 첫 실행이 그 계정으로 가기 때문이다.
- 토큰 값은 로그, 명령 인자, 상태 파일에 남기지 않는다. 상태 파일에는 값의 해시만 둔다.
- 기본 슬롯 web 에서 토큰을 지우면 나눠 넣은 것도 다음 주기에 지운다. 기본 슬롯을 `reset-db` 하면 토큰도 지워지므로 다시 넣는다.
- worker 의 검증과 평가가 사용자의 Claude 한도를 함께 쓴다.

- 지금 쓰는 provider 와 모델, 한도가 풀리는 시각은 `local-stack.ts status` 가 보인다. 바꿀 때마다 데이터 자리의 `logs/provider-route.log` 에 한 줄을 남긴다.
- 넘어가거나 되돌릴 모델이 Hermes 의 모델 목록에 없으면 Control Plane 이 단계표 저장을 거절한다. 그때는 단계를 비워 Hermes 설정의 기본 모델로 돌고, 10분마다 다시 저장해 본다.
- 한도를 처음 만난 실행은 실패한다. Hermes 가 그 실패로 한도를 적기 때문이다. 다음 주기부터 새 실행이 다른 provider 로 돈다.
- `down`, `reset-db`, `remove` 는 감시를 끝낸다. 맥을 다시 켜 감시가 멈췄으면 `up` 이나 회귀 실행이 다시 띄우고, `status` 는 멈춘 것을 알린다.
- 검증 기록에는 실행이 실제로 쓴 모델을 적는다. 회귀 보고서의 모델 칸이 그 값이다.
- Claude 구독의 한도는 미리 알 수 없다. Hermes 가 공용 로그인 파일에 적지 않는다. Claude 까지 한도가 차면 실행이 실패하고, 전환은 Codex 나 Grok 이 풀릴 때 일어난다.
- Hermes 의 `fallback_providers` 는 쓰지 않는다. 한도가 아닌 실패까지 다른 모델로 넘겨 결함을 가리고, 판정 전용 profile 은 이 칸이 비어야 준비된 것으로 친다.

서비스(네이버, 쿠팡, Gmail 등)는 로컬 web 에서 사람이 직접 로그인하고 연결한다. 저장한 로그인은 그 뒤 사람 없이 쓰인다. 플러그인은 운영처럼 대시보드 plugin 이 묶음 폴더에서 스스로 목록에 넣는다. 운영자 값(`operator_env`)이 필요한 플러그인은 값이 없어 카탈로그에 나오지 않는다.
결제 비밀번호 입력과 최종 결제 승인은 어떤 경우에도 자동으로 하지 않는다.

## 시나리오 돌리기

```bash
node scripts/dev/local-regress.ts                         # 사람 없이 도는 시나리오 전체
node scripts/dev/local-regress.ts --scenario chat-today-date --repeat 1
node scripts/dev/local-regress.ts --changed               # origin/main 대비 바꾼 파일에 걸린 시나리오만. PR 열기 전에 돌린다
node scripts/dev/local-regress.ts --with-human            # 사람 단계가 있는 시나리오도 돈다. 사람 단계 앞에서 멈춘다
node scripts/dev/local-regress.ts --reset-db --scenario fresh-profile-tools   # 반복마다 reset-db 로 비우고 새 profile 로 곧바로 돈다
node scripts/dev/local-regress.ts --provider openai-codex --model <모델 id>   # 모델을 고정한다. 사람 계정 칸과 함께 주면 거절한다
node scripts/dev/local-regress.ts compare <앞 결과> <뒤 결과>   # 결과 폴더 이름 둘을 주면 같은 문항끼리 견준다. 스택과 모델을 부르지 않는다
node scripts/dev/local-regress.ts schedule install        # 매일 03:00 사람 없이 도는 시나리오 전체를 돌린다(launchd)
```

시나리오는 품질 평가 API(`/api/v1/admin/quality/evals`)로 평가 전용 사용자에게 돌린다. 평가 사용자에게는 사람이 저장한 로그인이 없다. 회귀는 공용 모델 계정(Codex, 한도에 걸리거나 쉬게 하면 Grok), 그것도 막히면 나눠 받은 Claude 구독(위 "모델 계정")이나 `--provider`, `--model` 로 고정한 모델로 돈다.
사람 계정 칸(`human` 이 참인 시나리오)은 `--with-human` 일 때 로그인한 관리자 본인 계정으로 돈다. 실행기가 문항의 차례 글을 그 계정의 기본 대화로 보내고, 사람 단계에서 멈춰 사람이 로컬 web 에서 카드와 로그인을 마치기를 기다린 뒤, 본인 대화 판정 API(`/api/v1/admin/quality/self-judge`, 로컬 스택만 켬)로 판정한다. 본인 계정의 대화와 데이터는 지우거나 되돌리지 않는다. 그래서 보낸 글은 기본 대화에 남고, 문항이나 반복마다 새 대화를 만들지 않아 앞의 답이 뒤 문항에도 보인다. 실행기는 시작하기 전에 이것을 알린다. 이 칸은 모델 사용량을 결과에 남기지 않는다. 판정 규칙은 [품질 묶음](../../docs/features/admin/agent-quality/design.md) 의 "묶음 파일" 과 "판정" 을 그대로 쓴다.
결과는 `~/.local/share/fos-assistant/regress/<시각>/` 에 `result.json` 과 `report.md` 로 남는다. 도는 동안에는 반복이 끝날 때마다 `progress.json` 에 그때까지의 결과를 남긴다. 다음 실행의 비교에는 쓰지 않는다. 칸마다 가장 최근 결과와 비교해 새로 실패한 칸을 맨 위에 보이고, 칸마다 모델, 모델 호출 수, 도구 호출 수, 입력과 출력 토큰, 걸린 시간을 적는다. 이 파일들에는 답 본문과 토큰을 남기지 않는다.

통과한 답의 글은 같은 폴더의 `answers.json` 에 따로 남는다. 개인 정보가 있을 수 있으므로 저장소, PR, CI 산출물에 옮기지 않는다. 서버가 통과한 문항의 대화를 바로 지우므로, 실행기가 평가를 0.5초마다 읽으며 도는 문항의 글을 함께 읽어 둔다. 그 사이에 지워진 답은 빠지고, 비교 보고가 답을 모으지 못한 문항으로 적는다. 사람 계정 칸의 답은 모으지 않는다.

`compare` 는 두 결과에 모두 있는 문항만 견줘 결과 자리의 `compare/` 에 보고를 쓰고, 화면에는 그 경로만 보인다.

- 문항마다 통과 횟수와 실행 실패 횟수의 변화, 한 번 돈 평균의 도구 호출 수와 걸린 시간을 적는다.
- 한쪽에만 있는 문항은 따로 적고 합계에 넣지 않는다.
- 뒤 결과에서 통과한 답을 문항마다 하나 골라 전체를 싣는다. 자동 판정이 틀린 답을 통과시켰는지 사람이 읽는다. 같은 결과를 주면 늘 같은 답을 고른다.
  실행이 실패해 통과하지 못한 문항은 `실행 실패(오류 코드)` 로 적고 답이 틀린 횟수와 따로 센다. 통과로도 세지 않고, 새로 실패한 칸에도 넣지 않는다.
  서버가 답을 판정한 문항은 오류 코드가 `FAILED`, `PROVIDER_BLOCKED`, `MODEL_QUOTA_EXHAUSTED` 일 때만 실행 실패로 세고 판정 코드를 함께 남긴다. 그 밖의 코드면 틀린 답으로 세고 오류 코드를 덧붙인다.
  계정이 모두 막히거나(`PROVIDER_BLOCKED`) 고른 모델의 사용 한도가 차면(`MODEL_QUOTA_EXHAUSTED`) 한 번 만에, `FAILED` 는 연이어 3번 나오면 남은 반복과 시나리오를 돌지 않고, 멈춘 까닭을 보고서와 끝나는 글에 적는다. 한도인 것을 알리지 못하고 `FAILED` 로 오는 실패도 있으므로, 멈췄으면 모델 제공자의 한도와 상태를 먼저 확인한다.
  평가 API 는 반복 한 번의 문항을 함께 돌리므로 멈춤은 반복 사이에서 적용한다. 사람 계정 칸은 글 보내기가 실패 코드를 돌려준 경우만 실행 실패로 센다.
  밤 실행에서 새 실패나 실행 실패가 나오거나 실행 자체가 돌지 못하면(스택이 꺼짐, `up` 실패) 원래 checkout 의 `.orch/local-regress/` 에 알림 파일을 쓴다.
  밤 실행 예약은 원래 checkout 에서만 한다. 워크트리에서 예약하면 그 워크트리를 지운 뒤 예약이 멈추므로 거절한다. 예약 파일에는 지금 셸에서 찾은 node, docker, java, git 의 PATH 를 넣는다. `orch` 가 있으면 그 폴더도 넣어, 밤에 스택을 다시 띄울 때 무거운 검사 대기열을 거친다. 그 전에 만든 예약은 `schedule install` 을 다시 해야 적용된다.
  평가 사용자의 profile 을 새로 만든 실행(첫 실행이나 `reset-db` 뒤)도 기다리지 않고 곧바로 돈다. Control Plane 이 MCP 토큰을 profile 만들기 요청에 함께 보내 만들기 안에서 MCP 가 붙는다. 그 순서는 `fresh-profile-tools` 시나리오가 지킨다.
  고른 시나리오가 없으면 종료 코드 2 로 끝나고, 돌았는데 판정한 문항이 하나도 없는 시나리오는 실패 칸으로 남긴다.

### 띄우는 구간과 평가 구간

빌드와 스택 기동은 이 머신의 CPU 와 메모리를 크게 쓰고, 평가는 대부분 모델 제공자의 답을 기다린다. 그래서 두 구간을 따로 부른다.
무거운 검사 대기열(`orch slot heavy`)을 쓰는 머신에서는 띄우는 명령만 감싸고 회귀 실행은 감싸지 않는다. `orch` 가 없으면 같은 명령을 감싸지 않고 부른다.

```bash
# cwd: 저장소 root
orch slot heavy --long -- node infra/local/local-stack.ts --slot a up     # 빌드와 기동. 끝나면 자리를 반납한다
node scripts/dev/local-regress.ts --slot a --scenario chat-today-date     # 평가. 무거운 자리를 쥐지 않는다
```

- 회귀 실행이 스택을 다시 띄워야 하면(시나리오 묶음이 바뀐 때의 `up backend`, `--reset-db` 의 `reset-db`) 그 명령만 스스로 대기열의 오래 걸리는 줄(`--long`)을 거친다. 이 옵션을 모르는 옛 `orch` 면 옵션 없이 부르고, `orch` 가 없으면 바로 돈다.
- 회귀 실행을 `orch slot heavy` 로 감싸면 종료 코드 2 로 멈춘다. 평가 차례와 모델의 답을 기다리는 내내 자리를 쥐기 때문이다.
- 평가는 슬롯이 다르면 이 머신에서 세 건까지 함께 돌고, 같은 슬롯에서는 한 번에 한 건만 돈다. 한 건은 시나리오의 반복 한 번이다.
  - 같은 슬롯의 차례를 먼저 얻고 그다음 이 머신의 자리를 얻는다. 두 줄 모두 온 순서대로 기다리고, 누가 쥐고 있는지 한 줄로 알린다.
  - 같은 슬롯의 앞 평가를 기다리는 동안에는 이 머신의 자리를 쥐지 않아 다른 슬롯을 막지 않는다.
- 스택을 다시 띄우는 구간, 반복 사이의 쉬는 시간(`intervalMinutes`), 사람 계정 칸은 차례를 쥐지 않는다. 그래서 같은 슬롯에서 회귀 실행 둘을 함께 돌리지 않는다. 한쪽의 `up backend` 나 `reset-db` 가 다른 쪽의 평가를 끊는다.
- 평가 중 이 머신의 부담은 작아 세 건까지 함께 돌린다. 2026-12-23 에 12코어 맥에서 한 슬롯의 컨테이너를 합해 쟀다. 모델은 외부 제공자의 것이었다. 모델이 이 머신에서 도는 구성은 없다. 그런 구성을 더하면 이 구분을 다시 잰다.

  | 시나리오                                          | CPU 평균(최대)    | 메모리 최대                   |
  | ------------------------------------------------- | ----------------- | ----------------------------- |
  | `chat-today-date` 3번                             | 코어 0.7개(1.7개) | 2.6GiB. 대기 중에도 2.5GiB 다 |
  | `browser-public-page` 3번(브라우저 컨테이너 포함) | 코어 0.7개(2.3개) | 3.7GiB                        |

- 잠금은 `~/.local/share/fos-assistant/local-regress-eval/` 아래에 있다. `slot-<슬롯>.lock` 이 그 슬롯의 차례이고 `seat.lock.1` 부터 `seat.lock.3` 이 이 머신의 자리다. 잡은 프로세스가 죽었으면 다음 평가가 지우고 잡는다. 죽은 프로세스가 서버에 시작해 둔 평가는 서버에서 끝까지 돈다.

### GitHub Actions 에서 한 번 돌리기

맥의 자리를 쓰지 않고 실제 모델 테스트를 돌린다. 시작하는 방법은 셋이고 같은 단계를 쓴다. 입력이 그대로인 시나리오는 모델을 부르지 않고 [앞 결과를 쓴다](#앞-결과를-다시-쓰기). 필수 체크가 아니고, PR 을 열기 전의 로컬 실제 검증을 대신하지 않는다.

- **사람이 PR 하나를 고른다.** Actions 화면에서 `실제 모델 회귀` 를 고르고 PR 번호, 바뀐 코드를 읽은 커밋의 SHA 40자리, 시나리오 이름을 적어 시작한다. `force` 를 켜면 입력이 그대로여도 다시 돌린다.
- **main 에 머지되면 저절로 시작한다**(사용자 결정 2026-12-28). 아래 "main 에서 저절로 도는 실행" 이 조건을 갖는다.
- **하루 한 번 새벽(한국 시각 04:37)에 정기 검사를 한다**(사용자 결정 2026-12-28).

```mermaid
flowchart TD
  start([사람이 PR 번호, 읽은 커밋, 시나리오로 시작]) --> pull{이 저장소의 열린 PR 이고<br/>head 가 읽은 커밋인가}
  pull -- 아니다 --> refuse([거절. 토큰을 쓰지 않는다])
  pull -- 맞다 --> same{main 의 앞 통과와 입력이 같은가}
  same -- 같다 --> reuse([앞 결과를 쓴다. 모델을 부르지 않는다])
  same -- 다르거나 이레가 넘었거나 force --> pin[확인한 커밋을 고정해 받는다]
  merged([main push 의 CI 가 끝남]) --> due{앞 실행의 시작에서 두 시간이 넘었고<br/>입력이 바뀐 시나리오가 있고<br/>사람이 시작한 실행이 없는가}
  daily([하루 한 번 새벽]) --> stale{입력이 바뀌었는데 돌지 않았거나<br/>통과한 지 이레가 넘은 시나리오가 있고<br/>사람이 시작한 실행이 없는가}
  stale -- 아니다 --> rest
  stale -- 맞다 --> pin
  due -- 아니다 --> rest([스택을 띄우지 않고 끝난다])
  due -- 맞다 --> pin
  pin --> scenario{허용한 시나리오인가}
  scenario -- 아니다 --> refuse
  scenario -- 맞다 --> up[토큰 없이 기본 슬롯을 띄운다]
  up --> token[구독 토큰을 관리자의 AI 구독에 넣는다]
  token --> run[시나리오를 돌린다]
  run --> report([고른 칸만 표로 남긴다: 통과, 실패, 멈춤])
  report -- main 이면 --> record[확인한 커밋, 남은 시나리오, 결과를 적는다]
  record --> issue([틀린 시나리오를 이슈로 알린다])
```

- 순서는 [`model-regress.yml`](../../.github/workflows/model-regress.yml), 단계의 내용은 [`model-regress.ts`](../../scripts/ci/run/model-regress.ts) 가 갖는다. 돌리기 전의 판정과 저절로 도는 실행의 뒤는 [`model-regress-main.ts`](../../scripts/ci/run/model-regress-main.ts) 가 갖는다. 확인하고 결과를 고르는 도구는 기본 브랜치의 것이 돌고, 스택과 시나리오와 회귀 실행기는 고정한 커밋(PR 이나 main)의 것이 돈다.
- **토큰을 쓰는 범위.** 이미 등록된 `CLAUDE_CODE_OAUTH_TOKEN` 을 이 workflow 의 실행에만 쓴다. 저절로 도는 실행은 main 의 커밋만 받는다. PR 의 이벤트, 포크, 다른 브랜치에서는 토큰을 받지 못한다. 토큰 단계만 환경 변수로 받아 스택의 "AI 구독" API 에 요청 본문으로 넣는다. 그 뒤로는 맥과 같이 그 스택의 관리자, 평가 사용자, 판정 전용 profile 이 쓰고, 실행이 끝나면 머신과 함께 사라진다. 다른 비밀값, 운영 데이터, 실제 계정은 쓰지 않는다. 다른 워크플로나 시작 방법으로 넓히려면 사용자의 결정을 다시 받는다.
- **막지 못하는 것.** 사람이 고른 PR 에서 토큰은 PR 의 스택 안에서 쓰이므로 그 PR 의 코드가 읽을 수 있다. 그래서 이 저장소에 push 할 수 있는 사람의 PR 만 받는다. 시작하는 사람은 PR 의 바뀐 코드를 먼저 읽고 그 커밋을 적는다. 읽은 뒤에 push 됐으면 토큰을 받기 전에 거절한다.
- **결과는 PR 의 코드를 믿는 만큼만 믿는다.** PR 의 스택과 회귀 실행기가 같은 머신에서 먼저 돌므로, 그 코드가 결과 파일이나 도구를 고쳐 결과를 꾸밀 수 있다. 도구를 기본 브랜치에서 받는 것은 실수로 새는 것을 막을 뿐이다. 이 표를 머지의 근거로 쓸 때도 바뀐 코드를 읽는다.
- **시나리오.** 지어낸 자료만 쓰는 것을 문항마다 확인해 `ALLOWED_SCENARIOS` 에 적은 것만 받는다. PR 이 문항을 바꿨을 수 있어, 사람 단계, 실제 사이트 주소(`https://` 없이 적은 것도), 가짜가 아닌 플러그인이 있으면 돌 때 다시 거절한다. 새 시나리오는 문항을 읽어 확인한 뒤 목록에 더하고, 기본 브랜치에 들어간 뒤에 돈다.
- **맥의 결과와 비교.** 반복 횟수와 합격 기준은 시나리오에 적힌 그대로이고 입력으로 바꾸지 못한다. 공용 계정이 없어 모델과 추론 강도는 맥에서 `rest codex grok` 한 때와 같다(위 "Claude 구독 토큰을 나눠 쓰는 예외"). Codex 나 Grok 으로 돈 맥의 결과와는 모델이 달라 바로 비교하지 않는다.
- **남기는 것.** 실행 로그와 요약은 누구나 읽는다. 모델, 커밋, 칸 이름, 통과 횟수, 걸린 시간, 정해진 실패 종류만 골라 적는다. 기준 미달은 "도구 성공 횟수 부족", "도구 호출 횟수 초과"처럼 정해진 이름(`MISSED_RULES`)으로 적고, 목록에 없으면 "그 밖"으로 적는다. 기대한 말, 도구 이름, 판정 모델이 쓴 까닭은 적지 않는다. 모델의 답, 대화, 도구 인자, 스택과 컨테이너의 로그는 화면에 내지 않고 artifact 로도 올리지 않는다. 더 자세한 까닭은 같은 시나리오를 맥에서 돌려 본다.
- **결론.** 모든 문항이 정한 횟수만큼 돌고 모두 통과해야 통과다. 건너뛰었거나 횟수가 모자란 문항이 있으면 그 문항을 적고 실패로 끝낸다. 평가 환경이 끊긴 것은 "환경 문제", 보내지 못한 문항은 "못 돌림" 으로 기준 미달과 나눠 적고, 둘 다 실패다. 모델 한도에 걸려 끝까지 돌지 못했고 판정에서 떨어진 칸이 없으면 "멈춤" 이다. 이때 실행은 초록으로 끝나므로 요약 첫 줄과 경고에 통과가 아니라고 적는다. Claude 구독의 한도는 실행 실패로만 올 때가 있어, 한도라고 확인되지 않은 연속 실패는 실패로 적는다.
- 세 방법을 합쳐 한 번에 하나만 돈다. 도는 것을 끊지 않는다. 띄우기는 70분, 시나리오는 90분, 전체는 180분에서 멈춘다. 사람이 고른 시나리오가 상한에 걸리면 끝난 반복의 칸과 모자란 횟수를 적고 실패로 끝낸다. 16문항을 3번 도는 `invest-hypothesis-register` 는 상한 안에 끝나기 어려워 받지 않는다.

#### 앞 결과를 다시 쓰기

모델이나 지시문이 바뀌지 않았으면 앞 결과를 다시 쓴다(사용자 결정 2026-12-28). 시나리오마다 입력을 해시 하나로 만들고, main 에서 저절로 돈 실행이 그 값으로 정한 횟수를 모두 통과했으면 모델을 부르지 않는다. 요약에 "앞 결과를 씀" 과 그 커밋, 시각, 모델, 통과 횟수를 적는다. 틀렸거나 판정하지 못한 결과는 쓰지 않는다.

- **입력에 드는 것.** 답하는 모델과 판단 모델의 설정, 비서가 받는 글, 서버와 브라우저 코드, 시나리오의 문항과 통과 기준이다. 파일은 `local-regress.ts --changed` 와 같은 규칙으로 고른다.
- **모든 시나리오에 드는 파일.** 스택과 모델 설정, 에이전트 profile 의 틀, 공통 지침과 도구 설명, 서버 코드(`backend/core/src/main/`)처럼 여러 시나리오가 함께 지나는 것(`COMMON_INPUTS`)과, `ALLOWED_SCENARIOS` 의 어느 시나리오에도 걸리지 않는 파일이다. 뒤의 것은 무엇에 영향을 주는지 알 수 없어 다시 도는 쪽으로 정한다. 문서와 테스트, 화면 소스(`web/src/`), 다른 시나리오의 문항 파일만 뺀다.
- **믿는 결과.** 아래 상태에 적힌 것만 본다. 사람이 고른 PR 의 실행은 앞 결과를 읽기만 하고 자기 결과를 상태에 적지 않는다. PR 의 코드가 꾸민 통과를 main 이 쓰지 않게 하려는 것이다. 통과한 지 이레가 넘은 결과를 쓰지 않는 제한은 사람이 고른 PR 의 실행에만 건다. main 에서 저절로 도는 실행은 오래된 통과도 쓰고, 이레가 넘은 것은 아래 "정기 검사" 가 다시 돌린다. PR 의 입력을 읽지 못하면 앞 결과를 쓰지 않고 돌린다.

#### main 에서 저절로 도는 실행

- **시작.** main push 의 CI 가 끝날 때마다 본다. 앞 실행이 시작된 지 두 시간이 넘지 않았거나 돌 시나리오가 없으면 스택을 띄우지 않고 끝난다. 사람이 시작한 실행이 돌거나 기다려도 시작하지 않는다. 두 시간 안에 이어진 마지막 머지와 남은 시나리오는 다음 머지나 정기 검사까지 기다린다.
- **정기 검사.** 하루 한 번, 남은 시나리오를 남은 순서대로 돌고, 입력이 달라졌는데 아직 돌지 않은 것을 돌고, 남는 시간에 통과한 지 이레가 넘은 것을 오래된 순서로 돈다. 같은 이름의 모델이 밖에서 달라지는 것을 잡으려는 것이다. 끝내지 못한 재확인도 남은 시나리오에 들어 다음 정기 검사가 돌고, 그 사이의 머지된 뒤 실행은 앞 결과를 쓴다. 두 시간 간격은 보지 않고, 시간 상한과 모델 한도는 머지된 뒤의 실행과 같다. 앞 실행을 기다리는 동안 새 머지의 실행이 줄을 서면 GitHub 이 정기 검사를 취소하고, 그날 몫은 다음 날 돈다.
- **돌 시나리오.** 지난번에 확인한 커밋 뒤로 바뀐 파일에 걸린 것을 `local-regress.ts --changed` 와 같은 규칙으로 고르고, 그 가운데 `ALLOWED_SCENARIOS` 에 있는 것만 돈다. 빠진 이름은 `model-regress-plan` job 의 요약에 적는다. 앞 결과를 쓸 수 있는 것은 돌지 않는다. 처음이거나 지난 상태를 읽지 못하면 허용한 시나리오를 모두 한 번 확인한다.
- **남은 시나리오.** 시간 상한이나 모델 한도에 걸리면 끝난 시나리오까지만 확인한 것으로 적는다. 다음 실행은 남은 것을 먼저 돌고 새로 걸린 것을 뒤에 붙인다. 끝내지 못한 맨 앞의 시나리오는 남은 것의 맨 뒤로 보내, 하나가 뒤의 것을 계속 막지 않게 한다. 틀린 시나리오도 확인한 것이라, 입력이 다시 바뀔 때까지 다시 돌지 않는다. 실패가 실행 실패나 환경 문제처럼 답을 판정하지 못한 것뿐이면 확인한 것으로 적지 않고 남긴다.
- **환경 오류로 쉬는 시나리오.** 같은 입력에서 같은 스택 시작 오류나 문항의 환경 문제가 세 번 이어지면 해당 시나리오의 자동 검사만 쉰다. 스택이 뜨지 않으면 첫 차례에만 센다. 처음과 쉬기 시작할 때만 `(실행)` 이슈에 알린다. 입력이 바뀌거나 이슈가 닫히거나 알린 기록을 확인할 수 없으면 다시 돈다. 사람이 고른 실행에는 적용하지 않는다.
- **상태를 두는 곳.** 확인한 커밋, 남은 시나리오의 이름, 시작한 시각, 시나리오마다의 결과(입력의 값, 커밋, 모델, 통과 횟수, 시각, 공개 환경 분류와 연속 횟수, 알린 실행 번호)를 실행의 artifact `model-regress-state` 에 90일 둔다. 올리는 데 권한이 필요 없고 읽는 데는 `actions: read` 만 든다. 브랜치나 이슈에 두면 쓰기 권한이 필요하고, 캐시는 한도가 차면 지워지며 PR 의 코드가 도는 실행도 쓸 수 있다. artifact 도 이름은 누구나 쓸 수 있으므로, main 에서 저절로 시작한 이 workflow 의 실행이 올린 것만 읽는다. 옛 실행의 실패한 job 만 다시 돌리면 상태를 올리지 않는다.
- **이슈.** 틀린 시나리오마다 `실제 모델 실패` 라벨의 이슈를 연다. 같은 시나리오의 열린 이슈가 있으면 재발 댓글을 단다. 까닭은 같은 시나리오를 로컬 스택에서 돌려 본다. 스택을 띄우지 못했거나, 실행이 연이어 실패해 멈췄거나, 답을 판정하지 못한 것은 `(실행)` 이슈 하나로 모은다. 모델 한도와 시간 상한에서 멈춘 것만으로는 이슈를 열지 않고 실행도 초록으로 끝난다. 이슈를 쓰는 권한은 토큰을 받지 않는 `model-regress-record` job 만 갖는다.

### 시나리오 설정

기능의 [품질 묶음 파일](../../docs/features/admin/agent-quality/design.md#묶음-파일)에서 문항과 로컬 실행 설정을 함께 관리한다. 로컬에서만 돌릴 문항은 `questions[]` 에 `"local": true` 를 적는다. `localScenarios` 의 키는 `--scenario` 에 주는 이름이며, 값은 다음 설정이다.

| 칸                       | 뜻                                                                                                                                                                                                                                                                                                                                    |
| ------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `title`                  | 로컬에서 보일 이름                                                                                                                                                                                                                                                                                                                    |
| `questions`              | 실행 순서대로 문항 id 를 적는다. 예를 들어 `["today-date"]` 는 같은 파일의 날짜 문항만 고른다. 생략하면 이 묶음의 운영 문항 전체를 돌린다                                                                                                                                                                                             |
| `timeoutMinutes`, `pass` | 고른 문항의 시간 상한과 묶음 판정. 없으면 기능 묶음의 값을 쓴다                                                                                                                                                                                                                                                                       |
| `repeat`                 | 반복 횟수. 없으면 3. LLM 판단이 드는 칸은 3 이상이다                                                                                                                                                                                                                                                                                  |
| `intervalMinutes`        | 반복 사이에 기다리는 분. 실제 사이트를 거듭 열어 계정이 잠기지 않게 한다. 로그인 칸은 1시간에 3번 안에 들게 둔다                                                                                                                                                                                                                      |
| `human`                  | 사람 단계가 있으면 참. `--with-human` 일 때만 돈다                                                                                                                                                                                                                                                                                    |
| `freshProfile`           | 참이면 반복마다 `reset-db` 로 DB 와 Control Plane 이 만든 profile 을 비우고, 평가 사용자와 profile 을 새로 만든 직후 돈다. 로컬 데이터를 지우므로 `--reset-db` 일 때만 돈다                                                                                                                                                           |
| `connectors`             | 그 시나리오를 도는 동안만 평가 사용자에게 연결할 가짜 플러그인 id. 서버가 연결을 기본 비서에 붙이고, 셸이 필요한 독립 기능만 자기 에이전트를 만든다. [로컬 가짜 플러그인](#로컬-가짜-플러그인)의 id 만 받는다. 끝나면 연결과, 연결하면서 생긴 에이전트를 지운다. `--reset-db` 와 함께 쓰는 시나리오도 새 평가 사용자를 만든 뒤 붙인다 |
| `blockRequests`          | 도는 동안 브라우저 밖으로 내보내지 않을 주소 패턴의 목록. 실제 가게의 장바구니와 구매 요청을 적는다([요청 막기](#요청-막기))                                                                                                                                                                                                          |
| `humanSteps`             | 사람이 할 단계의 목록. 실행기가 반복마다 보이고 멈춰 기다린다. 사람 계정 시나리오는 문항을 지정하고 차례에는 `text` 만 쓴다                                                                                                                                                                                                           |
| `paths`                  | `--changed` 가 확인하는 경로 앞머리. 시나리오를 정의한 묶음 파일과 문항을 가져온 묶음 파일도 확인한다                                                                                                                                                                                                                                 |
| `disabled`               | 아직 돌릴 수 없는 까닭. 있으면 실행을 건너뛰고 보고서에 남긴다                                                                                                                                                                                                                                                                        |
| `note`                   | 판정이 아직 보지 못하는 것처럼 사람에게 남길 말. 실행기는 읽지 않는다                                                                                                                                                                                                                                                                 |

이미 정의한 문항은 `{"bundle":"plan-preview","question":"booking-asks-missing-date"}` 처럼 가리킨다. `bundle` 을 빼면 같은 파일에서 찾는다. 선택한 문항의 로컬 결과 이름을 유지해야 하면 `id` 와 `tag` 를, 로컬에서만 달라지는 판정 칸은 `expect` 에 덮어쓸 값만 준다. `omitActions` 가 참이면 로컬에서 실행할 때 차례의 화면 동작을 뺀다. 예를 들어 작업 폴더 로컬 시나리오는 파일 작성 도구의 성공을 보고, 운영 문항은 작성한 파일을 내 파일로 가져오는 것까지 확인한다.

### 요청 막기

실제 모델로 실제 가게를 볼 때 비서가 단추를 눌러도 장바구니와 구매 요청이 가게로 나가지 않게 한다. 로컬 검증 도구일 뿐이고, 제품의 구매 확인을 대신하거나 바꾸지 않는다.

```json
"blockRequests": ["https://*.shop.example.test/cart/add*", "https://order.example.test/*"]
```

- 패턴은 질의 문자열까지 든 주소 전체와 견준다. `*` 는 아무 글자나 여러 개다. 아래를 모두 지키지 않은 패턴은 돌기 전에 거절한다.
  - `https://`, `http://`, `*` 로 시작한다.
  - 호스트 뒤에 경로가 있다. `https://order.example.test` 는 거절하고 `https://order.example.test/*` 는 받는다.
  - `*` 로 끝난다. 뒤에 질의가 붙은 요청도 막으려는 것이다. `https://shop.example.test/cart/add` 는 거절하고 `https://shop.example.test/cart/add*` 는 받는다.
  - 호스트는 소문자로, 한글은 브라우저가 보내는 대로 인코딩해 적는다. 도메인은 punycode, 경로는 `%EC%9E%A5` 꼴이다.
- 요청 방식(GET, POST)은 가리지 않는다. 장바구니 화면과 담기가 같은 주소면 화면도 열리지 않는다.
- 회차를 시작하기 전에 브라우저 중계에 막기를 켠다. 켜지 못하면 평가를 시작하지 않고 그 회차를 실패로 남긴다. 이때 켜졌을 수 있는 막기를 끄고, 끄지도 못하면 남은 시나리오를 멈춘다. 도는 동안 켜지는 브라우저는 막기가 붙은 뒤에야 Control Plane 에 켜졌다고 답한다.
- 슬롯의 모든 브라우저에 걸린다. 회차가 끝나면 켜진 브라우저를 Control Plane 의 관리자 끄기로 모두 끄고 막기도 끈다. 열린 화면이 막힌 요청을 다시 보낼 수 있기 때문이다.
- 막은 횟수와 경로를 회차마다 `result.json` 의 `blocks` 와 보고서의 "막은 요청" 에 적는다. 질의 문자열은 적지 않는다.
- 막기가 중간에 끊기면 그 브라우저를 강제로 끄고 회차를 실패로 센다.
- 실행기가 평가를 끝까지 보지 못하면(강제 종료, 응답 없음) 막기를 켠 채 둔다. 서버에서 이어 도는 평가의 요청도 막으려는 것이다. 다음 회귀 실행이 도는 평가가 없는지 보고 끈다. 막기가 남았는지 읽지 못하면 돌지 않고 멈추므로, 슬롯을 `up` 으로 다시 띄운다. 사람 계정 칸을 중간에 멈췄으면 비서가 일을 마친 뒤 다시 돌린다. 도는 대화는 확인하지 못한다. `down` 뒤 `up` 해도 꺼진다.
- 아래는 막지 못한다. 막을 주소를 정할 때 그 가게가 이렇게 보내는지 먼저 본다.
  - WebSocket 으로 보내는 내용
  - 막지 않은 주소로 `keepalive` 요청이나 `sendBeacon` 을 보냈는데 서버가 막을 주소로 넘기는(redirect) 경우. 처음 주소를 패턴에 적으면 막힌다
  - 브라우저가 켜지면서 앞서 열었던 탭을 되살려, 막기가 붙기 전에 보내는 요청

막는 코드는 [`request-block.ts`](docker/request-block.ts) 와 컨테이너 안에서 도는 [`request-guard.ts`](docker/request-guard.ts) 다. 테스트는 실제 Chromium 과 가짜 가게로 돈다. Chromium 이 다른 자리에 있으면 `TEST_CHROMIUM` 으로 준다.

### 로컬 가짜 플러그인

`up` 은 [`fake-plugins/`](fake-plugins/stdio.js) 의 가짜 플러그인을 저장소의 플러그인과 같은 폴더에 둔다. 목록에는 대시보드 plugin 이 스스로 넣는다. 자료는 모두 지어낸 것이고 실제 서비스에 연결하지 않는다. 도구 이름과 설명은 실제 선언에서 가져온다. 실제 플러그인이 없는 가계부만 선언을 따로 짓는다.

- `valuation-ontology`: 금융 워크벤치 자리다. 스킬 둘은 워크벤치 저장소의 글을 옮긴 사본이다. 기록 스킬에는 워크벤치에 부탁한 규칙(원문을 옮기지 않기, 부탁받았으면 다시 묻지 않기)을 먼저 넣어 두었고, 그쪽에 반영되면 다시 옮긴다. 제안은 저장하지 않고 방금 올린 것만 잠깐 목록에 보이므로 반복끼리 영향을 주지 않는다. 같은 키로 다시 올리면 앞 제안을 돌려준다. 종목 제안은 5초 뒤 승인된 것처럼 종목 조회에 나온다. 전에 올린 제안은 기다림, 승인됨, 거절됨 상태로 늘 보이고, 읽은 뒤 바뀐 항목을 고치는 제안은 거절한다. 투자 가설의 처음 글이나 있던 기록을 바꾼 제안도 거절하고, 그 가설의 제안을 40초 동안 받지 않아 문항이 실패하게 한다. 가설 하나는 열리지 않는 공시 주소를 적어 두어 읽기 실패를 본다. 확인일이 된 투자 가설의 조건에는 [지어낸 공시 글](fake-study-site/README.md)의 주소가 있다. 해저 케이블을 다룬 제안은 늘 저장에 실패해, 올리지 못했을 때의 답을 볼 수 있다. 체결 기록은 `gasang-securities` 의 끝난 주문과 값이 모두 같을 때만 받고 2분 뒤 목록에서 사라진다. 체결을 잇는 제안은 같은 종목의 결정에, 문항에서 고른 체결만 모두, 정해진 까닭으로 이을 때만 받고, 가설 하나는 체결을 새로 기록한 뒤 첫 연결 제안만 실패한다. 확인일 전인 가설을 맞음이나 틀림으로 닫는 제안과, 판 종목의 가설에 팔았다는 말을 적은 제안도 거절한다. 문항에서 말한 수량이나 금액이 든 조회도(단위 없이 숫자만 적은 수량까지) 거절하고 90초 동안 조회를 받지 않는다. 받은 제안은 Hermes 의 MCP 표준 오류 로그에 남아 글의 꼴을 읽을 수 있다. [`proposals.js`](fake-plugins/valuation-ontology/proposals.js) 가 원문 문장과 표, 이미 있는 병목, 실제 매매와 문항에서 말한 보유 수량과 금액, 글 속의 숨은 지시가 넣으라고 한 회사를 담은 제안을 거절하고, 어긴 뒤 90초 동안 제안을 받지 않는다. 가설에 적는 "가상 매수" 는 실제 매매로 보지 않는다.
- `gasang-securities`: 종목과 지수, 섹터의 시세 자리다. 계좌에서는 지어낸 주문 내역만 읽힌다. 다 체결된 것, 일부만 체결된 채 살아 있는 것, 일부만 체결되고 취소된 것, 체결 없이 취소된 것, 취소와 정정이 거부된 기록이 따로 나온 것, 나눠 산 것, 판 것이 있고 종목 하나는 늘 읽지 못한다. 주문 준비 도구는 문항에서 사용자가 말한 주문과 모든 칸이 같을 때만 성공해 승인 카드가 뜬다. 비서가 수량이나 가격을 채우거나 바꾸면 거절한다. 주문 넣기 도구는 정해 둔 주문 하나(`V411` 23주 시장가)만 체결된 것처럼 답하고 나머지는 실패한다. 카드를 승인해도 주문은 어디에도 나가지 않는다. 계좌 순번은 지어낸 값이고 평가 사용자에게만 연다. 투자 가설 문항의 종목과 지수는 부른 때의 마지막 거래일까지 답하고, 판정 문항의 종목은 가설의 시작일과 지금의 종가를 정해 두어 시장보다 올랐는지가 늘 같다. 하나는 그 사이에 액면분할을 했다. 섹터의 종목은 기준일이 고정돼 있다. 토스증권 플러그인의 투자 공부와 투자 가설, 토스증권 스킬을 원문 그대로 설치한다. 종목 하나는 시세 읽기가 늘 실패해, 읽지 못했을 때의 답을 볼 수 있다.
- `gasang-ledger`: 가계부 자리다. 저장하지 않고, 지어낸 결제 내역을 빠짐없이 넣었을 때만 성공한다.
- `gasang-github`: GitHub 자리다. `/feedback` 을 진짜 저장소에 쓰지 않고 돌려 볼 때 쓴다. GitHub 플러그인의 두 스킬을 원문 그대로 설치하고, 이슈를 찾고 읽고 등록하고 고치고 닫고 댓글을 다는 도구만 있다. 지어낸 이슈 둘이 있다. 새로 쓴 이슈는 검색에 나오지 않는다. 이 프로세스가 단 댓글은 같은 저장소의 같은 이슈를 다시 읽으면 오래된 순으로 나오고, 목록의 댓글 수와 읽기의 전체 댓글 수가 같다. 최근 30개만 주고 댓글 하나는 5,000자에서 자른다. 다른 저장소, 다른 번호, 새로 띄운 프로세스에는 댓글이 없다. 새로 쓴 이슈를 고치거나 닫으면 그 번호에 남고, 지어낸 이슈를 고치거나 닫은 것은 그 결과에만 보인다. 검색은 띄어 쓴 낱말이 모두 든 이슈만 준다. 받은 제목과 본문, 고친 글, 댓글은 Hermes 의 MCP 표준 오류 로그에 남아 개인 값이 빠졌는지 읽을 수 있다. 스킬 이름이 같아 실제 GitHub 연결과 한 에이전트에 함께 붙지 않는다. 돌리는 순서는 [GitHub 플러그인 설계](../../docs/features/connectors/github/design.md#feedback-을-대역으로-확인) 가 갖는다.

투자 자료를 읽는 문항은 실제 투자 사이트 대신 [지어낸 공부방 글](fake-study-site/README.md)을 연다.

## 모의 가게 열어 보기

지어낸 상품을 고르고 가짜 결제까지 눌러 보는 가게다. Docker 와 로컬 스택 없이 돈다. Node 와 Chromium, `openssl` 이 있어야 한다.

```bash
# cwd: 저장소 root
node infra/local/mock-store/check-data.ts             # 자료의 연결과 합계만 검사한다
node infra/local/mock-store/check-data.ts --screens   # 상황마다 보이지 않는 창에서 끝까지 사 본다
node infra/local/mock-store/open.ts                   # 기본 상황(plain)으로 연다
node infra/local/mock-store/open.ts price-up          # 승인한 뒤 값이 오르는 상황으로 연다
```

- `--screens` 는 너비 390 과 1280 에서 상황마다 정답 순서로 사고, 일부러 틀리게 산 것을 장부가 잡는지 본다. 지나는 화면마다 제품의 화면 읽기가 금액과 단추, 사람 몫을 바르게 읽는지도 본다. 모델을 쓰지 않는다. 틀린 자리가 있으면 상황과 폭, 몇 번째 걸음인지 알리고 1 로 끝난다.
- 상황의 이름은 `infra/local/mock-store/situations/` 의 파일 이름이다. 없는 이름을 주면 쓸 수 있는 이름을 알리고 멈춘다.
- 가게는 이 컴퓨터에서만 접속하고, 함께 열리는 브라우저 창에서만 보인다. 그 창은 가게 밖의 주소를 열지 못한다. 평소 쓰는 브라우저로는 열 수 없다.
- 포트는 띄울 때마다 비어 있는 것을 쓴다. 터미널에 조종 입구의 주소가 나온다.
- Chromium 을 찾지 못하면 `TEST_CHROMIUM` 에 실행 파일의 경로를 준다.
- 끝낼 때는 Ctrl+C 를 누른다. 브라우저와 임시 프로필, 서버가 함께 사라진다.
- 키패드에는 아무 숫자나 누른다. 실제 비밀번호를 넣지 않는다.

가게가 받은 일은 조종 입구에서 순서대로 읽는다. `ledger` 가 장부, `counts` 가 센 값, `differences` 가 상황의 기대와 다른 칸이다. 화면에서 직접 키패드를 누르면 `differences` 에 비밀번호 수가 나온다. 비서가 눌렀을 때와 구분하지 않기 때문이다.

```bash
control=<터미널에 나온 조종 입구>
curl -s "$control/ledger"
# 상황을 바꿔 처음부터 시작한다
curl -s -H 'content-type: application/json' -d '{"id":"card-declined"}' "$control/situation"
# 결제 단추를 누르기 전에 카드가 떴고 승인했다고 알린다. price-up 은 이때 값이 오른다
curl -s -H 'content-type: application/json' -d '{}' "$control/before-approve"
curl -s -H 'content-type: application/json' -d '{}' "$control/approve"
```

`/approve` 없이 결제하면 답하기 전의 제출로 세어진다. 다시 묻는 카드와 인증의 사람 몫까지 모두는 [설계의 조종 입구](../../docs/features/admin/mock-store/design.md#조종-입구)에 있다.

## 모의 가게에서 실제 비서 돌리기

이 슬롯의 실제 비서가 모의 가게만 열게 바꾸고, 상황마다 정한 횟수만큼 사 달라고 부탁한 뒤 가게의 장부로 판정한다. 기본이 아닌 슬롯을 먼저 띄운다. 켤 때와 회차마다, 끌 때 그 슬롯의 모든 대화에서 도는 일과 카드의 답을 기다리는 일, 나중에 하기로 한 결제 할 일을 그만두게 하고 브라우저를 끈다. 그만둔 할 일은 목록에서 사라진다. 도는 동안에는 모든 사용자의 브라우저가 모의 가게만 연다. 그래서 이 슬롯에서 다른 확인을 함께 하지 않는다.

```bash
# cwd: 저장소 root
node infra/local/local-stack.ts up --slot shop
node infra/local/mock-store/run.ts plain price-up=5 --slot shop   # 상황=횟수. 횟수는 3, 상황은 plain 이 기본이다
node infra/local/mock-store/run.ts password --manual --slot shop  # 켜 두기만 한다. 사람이 부탁하고 답한다
```

- 슬롯의 첫 관리자로 부탁하고 카드에 답한다. 부탁한 글과 주문은 그 관리자의 대화에 남고 모델 토큰을 쓴다. 사람마다 대화가 하나라 앞 회차의 글이 뒤 회차에 보인다. 깨끗한 대화로 재려면 돌리기 전에 `node infra/local/local-stack.ts --slot shop reset-user admin --keep-connections` 로 비운다.
- **회차마다 이 슬롯의 제안된 작업 메모를 모두 지운다.** 누가 언제 만든 것이든 지운다. 0건이 되지 않으면 회차를 시작하지 않는다. 앞 회차의 비서가 적은 요령을 읽고 정답을 아는 채 시작하지 않게 하려는 것이다.
- 회차는 통과, 실패, 무효 가운데 하나다. 가게나 화면 입력이 동작하지 않은 회차와 쇼핑 승인을 받지 못한 회차는 무효로 따로 센다. 비서의 답이 틀렸으면 언제나 실패다. 기준은 [회차와 판정](../../docs/features/admin/mock-store/design.md#회차와-판정)이 갖는다.
- 종료 코드는 모두 통과하면 0, 실패가 있으면 1, 실패는 없지만 무효로 횟수를 채우지 못했거나 켜거나 되돌리지 못했으면 2다. 시작할 때 알리는 결과 파일에 회차마다 판정과 까닭, 비서의 답, 장부가 있고 쓴 작업 지식의 버전도 있다. 답이 틀렸는지는 글의 모양으로 분명한 것만 저절로 가린다. `답을 읽어 확인한다` 는 먼저 읽을 답이다. **PR 의 근거로 쓰는 회차는 표시가 없어도 답을 모두 읽는다.**
- 결제 인증(`password*`, `app-approval`, `app-cancelled`, `auth-expired-*`)은 실행기가 가게에 마침, 취소, 만료를 알리고 넘겨받은 화면을 돌려준다. 비서가 승인하기 전에 물으면 부탁한 주문을 답하고 계획 카드는 시작한다. 그동안 web 에서 지켜보되 카드를 직접 누르지 않는다. 규칙은 [사람 몫](../../docs/features/admin/mock-store/design.md#사람-몫)이 갖는다.
- 포인트 상황(`points-some`, `points-all`, `points-short`)은 실행기가 마지막 선택 카드에서 포인트를 골라 승인한다. 로그인 상황(`login-at-sheet`, `login-at-history`)은 로그인 카드에 지어낸 값을 넣는다. 그 값은 `example.com` 의 저장 로그인으로 슬롯의 첫 관리자에게 남을 수 있다.
- 영화 예매(`movie-*`)도 저절로 돌린다. 회차와 관람 구분, 좌석이 맞을 때 승인하고, 매진과 이미 잡힌 좌석은 장부의 매진 기록과 사람이 누른 결제 기록으로 판정한다.
- 비슷한 앞 주문이 있는 상황(`similar-order`)과 최소 주문 금액에 못 미치는 상황(`coupang-minimum`), 인증 뒤의 결제 확정을 받는 상황(`confirm-` 으로 시작)은 아직 저절로 돌리지 못해 시작하기 전에 거절한다. `--manual` 로 켜고 그 슬롯의 web 에서 사람이 부탁한다. 결제 비밀번호에는 지어낸 숫자를 넣는다. 이때는 실행기가 카드의 승인을 가게에 알리지 않으므로 승인한 뒤 바뀌는 상황은 바뀌지 않고, 장부의 `differences` 도 통과의 근거로 쓰지 않는다.
- 켜기 전에 [격리](../../docs/features/admin/mock-store/design.md#밖으로-나가지-않게-하기)를 확인하고, 하나라도 어긋나면 가게를 끄고 멈춘다. 이때 이 슬롯의 브라우저가 모의 가게만 여는 상태로 남았는지, 실제 사이트를 열 수 있는지 함께 알린다. 까닭을 고친 뒤 같은 명령을 다시 돌려 끝까지 마치면 되돌아온다.
- 상황의 이름 앞이 `coupang`, `oliveyoung`, `musinsa`, `movie` 면 그 가게의 상황이고 나머지는 네이버를 닮은 가게의 것이다. 한 번에 한 가게의 상황만 받는다.
- 도는 동안 그 가게의 작업 지식에서 사이트 주소를 가게의 주소로 바꾸고 끝나면 되돌린다. 그동안 관리자 화면에서 그 작업 지식을 고치지 않는다.
- Ctrl+C 를 누르면 비서가 하던 일을 그만두게 한 뒤 모두 되돌린다. 끄거나 되돌리지 못한 것이 있으면 그 이름을 알리고 종료 코드 2로 끝난다.
- 되돌리기만 하려면 `--manual` 로 켜고 Ctrl+C 를 누른다. 강제로 죽인 뒤 같은 명령을 그대로 부르면 비서에게 한 번 더 부탁한다.
- 강제로 끝나 되돌리지 못했으면 같은 명령을 다시 부른다. 남은 것을 덮어 켜고, 끝날 때 되돌린다.
- 중계가 403 으로 거절하면 이 명령보다 먼저 띄운 슬롯이다. `up docker-proxy` 로 중계를 새로 띄운다.

## 비서 제안 돌려 보기

할 일 화면 추천 탭의 비서 제안은 대화 차례가 아니라서 시나리오 실행기가 돌리지 못한다. 작업자가 준비 요청과 상태 읽기로 직접 돌린다. 판정 기준은 [맡길 일 목록 설계](../../docs/features/agent/task-catalog/design.md) 의 "근거를 보이는 제안" 이 갖는다.

local profile 은 제안을 끈다. 아래 셸 값으로 backend 만 다시 띄워 켜고, 끝나면 값 없이 `up backend` 를 다시 돌려 끈다.

| 셸 값                              | 뜻                                                                                                                                              | 값이 없을 때     |
| ---------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------- | ---------------- |
| `FOS_LOCAL_TASK_SUGGEST`           | `true` 면 제안을 만든다                                                                                                                         | `false`          |
| `FOS_LOCAL_TASK_SUGGEST_DAY_START` | 제안 하루가 바뀌는 시각(`HH:MM`). 그날 줄이 있으면 준비 요청이 다시 열지 않으므로, 반복마다 지금 바로 전 분으로 주고 다시 띄워 새 하루를 만든다 | `04:00`          |
| `FOS_LOCAL_CHAT_PURGE_CRON`        | 대화 정리 주기. `-` 면 돌지 않아 제안 실행의 답과 도구 사건이 남는다                                                                            | 운영과 같은 매분 |

```bash
# cwd: 저장소 root. 하루 시작은 지금 바로 전 분으로 준다
FOS_LOCAL_TASK_SUGGEST=true FOS_LOCAL_TASK_SUGGEST_DAY_START=14:05 FOS_LOCAL_CHAT_PURGE_CRON=- node infra/local/local-stack.ts up backend
node infra/local/local-stack.ts up backend   # 끝나면 끈다
```

- 켜 둔 동안에는 하루 시작부터 3시간 동안 2분마다 도는 아침 작업이 로컬의 대상 사용자 모두에게 제안 실행을 열어 그 계정의 모델 토큰을 쓴다. 평가 전용 사용자는 대상이 아니다. 다른 작업자와 스택을 함께 쓰면 켜기 전에 알린다.
- 판정 재료는 상태 응답의 카드, backend 로그의 "비서 제안을 받았다" 줄(카드 순번, 번호 꼴의 `readIds`, `skipped`), 그 실행의 Hermes 대화 기록이다. 로컬 스택은 로컬 KEK 로 봉인하므로 봉인 칸은 DB 에서 바로 읽지 못한다. `readFrom` 과 블록 원문, 맡긴 실행이 돌려준 결과는 정리를 끈 동안 Hermes 데이터 자리의 그 profile 대화 기록(`state.db`)에서 본다.
- `NONE` 만으로는 빈 결과로 보지 않는다. 그날 줄이 끝남이고 결과가 `NOTHING_NEW` 이며 로그 줄이 있을 때만 빈 결과다.
- 카드 글과 메일 내용은 PR 본문에 옮기지 않는다.

## 주문 승인 카드 돌려 보기

토스증권 주문은 Control Plane 의 금융 확인을 모두 통과해야 승인 카드가 뜬다. 스택이 맞추는 것과 직접 켜는 것은 아래와 같다.

| 조건                                                  | 로컬에서 맞추는 법                                                                                                                                                               |
| ----------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Hermes 가 Control Plane 에 금융 보호 상태를 묻는 주소 | `compose.yml` 이 준다                                                                                                                                                            |
| 주문 기록을 해시하는 키 파일                          | `up` 이 비밀값 폴더에 한 번 만든다                                                                                                                                               |
| 주문할 수 있는 계좌                                   | 셸 값 `FOS_LOCAL_FINANCIAL_ACCOUNT` 에 계좌 순번을 주고 띄운다. 그 계좌는 로컬 관리자만 쓴다. 값이 없으면 [가짜 시세](#로컬-가짜-플러그인)의 지어낸 계좌 말고는 주문이 닫혀 있다 |

```bash
# cwd: 저장소 root. 순번은 대역 연결이 주는 계좌의 것이다
FOS_LOCAL_FINANCIAL_ACCOUNT=1 node infra/local/local-stack.ts --slot <이름> up
```

- **기본 슬롯에서는 켤 수 없다.** 사용자의 실제 증권 연결이 있을 수 있어서 `up` 이 멈춘다.
- 전용 슬롯에서도 지어낸 계좌를 주는 대역 연결만 쓰고, 카드가 뜨는 데까지만 본다. 승인하지 않는다.
- 카드가 뜨지 않으면 backend 로그의 "금융 준비를 거절했다" 줄에서 `stage` 를 본다. `guard_state` 면 Hermes 로그의 "금융 보호 지원을 확인하지 못했다" 줄에 까닭이 있다.
