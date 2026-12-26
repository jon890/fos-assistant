/** 도구가 만들어 사람이 읽지 않는 파일이다. PR 크기와 PR 리뷰가 함께 건너뛴다. */
export function generated(file: string): boolean {
  return (
    /(^|\/)(pnpm-lock\.yaml|bun\.lockb?|package-lock\.json|yarn\.lock|npm-shrinkwrap\.json|Cargo\.lock|poetry\.lock|uv\.lock|Pipfile\.lock|composer\.lock|Gemfile\.lock)$/.test(
      file,
    ) ||
    /(^|\/)(dist|build|\.next|coverage|__snapshots__|[^/]+-snapshots)\//.test(
      file,
    ) ||
    /\.(snap|min\.js|bundle\.js|js\.map|css\.map)$/.test(file)
  );
}
