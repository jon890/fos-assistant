import { Reply } from "lucide-react";
import { CopyButton } from "@/components/ui/copy-button";
import { TooltipButton } from "@/components/ui/tooltip-button";
import { VersionSwitcher } from "./version-switcher";
import type { VersionSlot } from "@/lib/message-versions";

export function MessageActions({
  content,
  latest,
  version,
  onVersionChange,
  onReply,
  copyLabel = "답 복사",
}: {
  content: string;
  latest: boolean;
  version?: VersionSlot;
  onVersionChange?(index: number): void;
  /** 이 메시지를 집어 입력창 위에 둔다(스펙 chat-reference REQ2) */
  onReply?(): void;
  copyLabel?: string;
}) {
  return (
    // 한 번만 쓰는 배치다. 넓은 폭에서 마지막 답이 아니면 마우스를 올리거나 초점이 들어올 때만 보인다.
    // 아래에 붙는 카드가 작은 단추의 넓힌 자리 위에 그려지지 않게 한 겹 올린다.
    <div
      className={`relative z-1 mt-2 flex ${latest ? "md:opacity-100" : "md:opacity-0 md:group-hover:opacity-100 md:group-focus-within:opacity-100"}`}
    >
      {version && onVersionChange ? (
        <VersionSwitcher slot={version} onChange={onVersionChange} />
      ) : null}
      <CopyButton text={content} label={copyLabel} />
      {onReply ? (
        <TooltipButton
          variant="outline"
          size="icon-xs"
          label="답장"
          onClick={onReply}
          className="ml-2.5 bg-background text-muted-foreground"
        >
          <Reply aria-hidden="true" />
        </TooltipButton>
      ) : null}
    </div>
  );
}
