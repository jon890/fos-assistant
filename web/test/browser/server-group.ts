// Playwright가 종료되면 exit 처리기가 웹 서버 그룹도 정리한다.
// 중단 때는 부모가 먼저 끝나도 손자 프로세스가 남지 않게 그룹 전체를 종료한다.
export function watchServerGroup(
  pid: number,
  beforeKill?: () => void,
): () => void {
  function interrupt(signal: NodeJS.Signals) {
    try {
      beforeKill?.();
    } finally {
      killGroup(pid, "SIGKILL");
    }
    process.exit(signal === "SIGINT" ? 130 : 143);
  }
  process.on("SIGINT", interrupt);
  process.on("SIGTERM", interrupt);
  return () => {
    process.off("SIGINT", interrupt);
    process.off("SIGTERM", interrupt);
  };
}

export function killGroup(pid: number, signal: NodeJS.Signals): void {
  try {
    process.kill(-pid, signal);
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code !== "ESRCH") throw error;
  }
}
