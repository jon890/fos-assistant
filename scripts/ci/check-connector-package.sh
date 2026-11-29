#!/usr/bin/env bash
# 같은 checkout에서 생성 entry를 비우고 Docker 빌드와 runner 재빌드의 모든 파일을 비교한다.
# 묶음에는 hermes/connectors 의 플러그인과 커리어 플러그인(connectors/career/plugin)이 함께 들어간다.
# 커리어 플러그인의 의존성(plugin/, scripts/)은 CI 가 이 스크립트 앞에서 설치한다.
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"
# Python을 부르는 기존 커넥터 검사가 다음 Docker context에 캐시를 남기지 않게 한다.
export PYTHONDONTWRITEBYTECODE=1
work="$(mktemp -d "${TMPDIR:-/tmp}/connector-package.XXXXXX")"
image="fos-connector-package-check:$(basename "$work" | tr '[:upper:]' '[:lower:]')"
container=""
connectors=()
# 생성 파일의 checkout 자리와 묶음 안 자리를 같은 순서로 둔다.
generated=()
installed=()
success=false
cleanup() {
  if [ -n "$container" ]; then docker rm "$container" >/dev/null 2>&1 || true; fi
  docker image rm "$image" >/dev/null 2>&1 || true
  for index in "${!generated[@]}"; do
    local file="${generated[$index]}"
    if [ -f "$work/original/$index" ]; then
      cp -p "$work/original/$index" "$file"
    elif [ "$success" = false ]; then
      rm -f "$file"
    fi
  done
  rm -rf "$work"
}
trap cleanup EXIT
mkdir "$work/original"
for connector in hermes/connectors/*/; do
  [ -f "$connector/assistant.json" ] || continue
  id="$(basename "$connector")"
  connectors+=("$id")
  generated+=("hermes/connectors/$id/dist/$id-mcp.js")
  installed+=("hermes/connectors/$id/dist/$id-mcp.js")
done
# 커리어의 묶음 안 자리는 assistant.json 의 id(fos-career)를 따른다.
for name in career-mcp.js career-local.js; do
  generated+=("connectors/career/plugin/dist/$name")
  installed+=("hermes/connectors/fos-career/dist/$name")
done
for index in "${!generated[@]}"; do
  file="${generated[$index]}"
  if [ -f "$file" ]; then cp -p "$file" "$work/original/$index"; fi
  # 선언한 생성 파일만 지운다. dist 아래의 다른 추적 파일은 그대로 둔다.
  rm -f "$file"
done
sha="$(git rev-parse HEAD)"
# build context 는 저장소 root 이고 복사 범위는 hermes/connectors/Dockerfile.dockerignore 가 정한다.
docker build -f hermes/connectors/Dockerfile --build-arg "SOURCE_COMMIT=$sha" -t "$image" .
container="$(docker create "$image")"
docker cp "$container:/bundle" "$work/bundle"
docker rm "$container" >/dev/null
container=""
bun run hermes/connectors/package.ts verify "$work/bundle" "$sha"
# 묶음 안 MCP 실행 파일만으로 서버가 뜨고 선언한 도구를 내는지 본다.
bun scripts/ci/check-connector-bundle-servers.ts "$work/bundle"
for index in "${!generated[@]}"; do
  mkdir -p "$(dirname "${generated[$index]}")"
  cp -p "$work/bundle/${installed[$index]}" "${generated[$index]}"
done
# 소스에서 entry를 다시 빌드한 뒤 기존 HTTP 대역과 재현성을 검사한다.
bash scripts/checks/check-connectors.sh
for id in "${connectors[@]}"; do
  cmp "$work/bundle/hermes/connectors/$id/dist/$id-mcp.js" "hermes/connectors/$id/dist/$id-mcp.js"
done
bun run hermes/connectors/package.ts build "$work/runner" "$sha"
bun run hermes/connectors/package.ts verify "$work/runner" "$sha"
diff -r "$work/bundle" "$work/runner"
# 새 checkout의 후속 Hermes 검사가 실행할 entry를 남긴다. 실패 때는 원래 상태로 돌린다.
success=true
echo "Docker와 runner의 전체 묶음, 소스에서 재빌드한 entry의 바이트가 일치했다"
