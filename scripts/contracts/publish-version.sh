#!/usr/bin/env bash
# 실행 시점의 최신 main 에서 계약 변경 조각을 버전 PR 로 올린다.
# 호출 전에 git 작성자와 origin 인증이 준비돼 있어야 한다.
# 푸시 직전에 main 이 바뀌면 최신 main 으로 다시 적용한다. 세 번을 넘기면 푸시하지 않고 실패한다.
# CONTRACT_VERSION_RECHECK_HOOK 은 테스트가 푸시 직전 재확인을 재현할 때만 둔다. workflow 는 비운다.
set -euo pipefail

if [ -z "${GITHUB_REPOSITORY:-}" ] || [ -z "${GITHUB_REPOSITORY_OWNER:-}" ] || [ -z "${APP_SLUG:-}" ]; then
  echo "GITHUB_REPOSITORY, GITHUB_REPOSITORY_OWNER, APP_SLUG 가 필요하다." >&2
  exit 1
fi

login="${APP_SLUG}[bot]"
script_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
attempt=0
while true; do
  attempt=$((attempt + 1))
  git fetch -q origin main
  base=$(git rev-parse origin/main)
  git checkout -q -B contract-version "$base"
  node "$script_dir/changes.ts" apply
  if git diff --quiet && git diff --cached --quiet; then
    git fetch -q origin main
    if [ "$(git rev-parse origin/main)" = "$base" ]; then
      echo "적용 결과가 비어 커밋하지 않는다."
      exit 0
    fi
  else
    git add -A -- contracts
    git commit \
      -m "docs(docs): 계약 변경 조각을 버전에 반영한다" \
      -m "main 에 들어온 순서대로 등급에 맞춰 info.version 을 올리고 기록 줄을 더한 뒤 조각을 지운다."
    if [ -n "${CONTRACT_VERSION_RECHECK_HOOK:-}" ]; then
      "$CONTRACT_VERSION_RECHECK_HOOK"
    fi
    git fetch -q origin main
    if [ "$(git rev-parse origin/main)" = "$base" ]; then
      break
    fi
  fi
  if [ "$attempt" -ge 3 ]; then
    echo "main 이 적용 중에 바뀌어 이 실행은 푸시하지 않는다." >&2
    exit 1
  fi
  echo "main 이 바뀌어 최신 main 으로 다시 적용한다."
done

if git fetch -q origin contract-version 2>/dev/null; then
  expected=$(git rev-parse FETCH_HEAD)
  git push -q --force-with-lease="refs/heads/contract-version:${expected}" origin HEAD:refs/heads/contract-version
else
  git push -q origin HEAD:refs/heads/contract-version
fi

json=$(gh pr list --repo "$GITHUB_REPOSITORY" --head contract-version --base main --state open \
  --json number,author,headRepositoryOwner,isCrossRepository)
number=$(node "$script_dir/version-pr.ts" --owner "$GITHUB_REPOSITORY_OWNER" --author "$login" <<<"$json")
if [ -z "$number" ]; then
  body=$(printf '%s\n\n%s\n' "main 에 쌓인 계약 변경 조각을 버전과 기록 줄로 반영한다." "같은 세션 검증: 해당 없음, 버전 봇")
  gh pr create --repo "$GITHUB_REPOSITORY" --base main --head contract-version \
    --title "docs(docs): 계약 변경 조각을 버전에 반영한다" \
    --body "$body"
fi
