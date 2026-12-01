import type {
  ContentDraftBlock,
  ContentDraftSnapshot,
} from "@/lib/content-draft-snapshot";

/** 사진은 주인 확인을 거치는 기존 대화 첨부 경로로 연다. 정규형 번호가 아니면 링크를 만들지 않는다. */
function Photos({
  ids,
  conversationId,
}: {
  ids: string[];
  conversationId: string;
}) {
  return ids.map((id, index) => (
    <span key={`${id}-${index}`}>
      {index > 0 ? ", " : null}
      {/^[1-9][0-9]*$/.test(id) ? (
        <a
          href={`/api/chat/conversations/${conversationId}/attachments/${id}`}
          target="_blank"
          rel="noopener noreferrer"
          className="underline underline-offset-4 hover:text-foreground-soft"
        >
          사진 {id}
        </a>
      ) : (
        `사진 ${id}`
      )}
    </span>
  ));
}

/** 문단은 글자 그대로 그린다. 에이전트가 쓴 글이라 HTML 이나 마크다운으로 읽지 않는다. */
function Block({
  block,
  conversationId,
}: {
  block: ContentDraftBlock;
  conversationId: string;
}) {
  switch (block.type) {
    case "paragraph":
      return <p className="whitespace-pre-wrap break-words">{block.text}</p>;
    case "image":
      return (
        <p className="break-words text-muted-foreground">
          <Photos ids={[block.assetId]} conversationId={conversationId} />
          {block.caption ? ` · ${block.caption}` : null}
        </p>
      );
    case "sticker":
      return <p className="text-muted-foreground">스티커 {block.code}</p>;
    case "map":
      return (
        <p className="break-words text-muted-foreground">
          지도 · {block.name} ({block.address})
        </p>
      );
  }
}

/** 원고 저장 카드가 승인 전에 보이는 미리보기다. */
export function SnapshotView({
  snapshot,
  conversationId,
}: {
  snapshot: ContentDraftSnapshot;
  conversationId: string;
}) {
  const { preview } = snapshot;
  const meta = [
    preview.category ? `분류 ${preview.category}` : null,
    preview.tags.length > 0 ? `태그 ${preview.tags.join(", ")}` : null,
  ].filter(Boolean);
  const photoLines = [
    ["content-draft-assets", "넣는 사진", snapshot.assetIds],
    ["content-draft-omitted", "넣지 않는 사진", snapshot.omittedAssetIds],
  ] as const;
  return (
    <>
      <div
        data-testid="content-draft-preview"
        className="flex flex-col gap-2 rounded-md bg-muted px-3 py-2 text-sm"
      >
        <p className="break-words font-medium">{preview.title}</p>
        {meta.length > 0 ? (
          <p className="break-words text-xs text-muted-foreground">
            {meta.join(" · ")}
          </p>
        ) : null}
        {preview.blocks.map((block, index) => (
          <Block key={index} block={block} conversationId={conversationId} />
        ))}
      </div>
      {/* 넣지 않는 사진도 따로 보인다. 모든 사진을 넣었다고 말하지 않는다. */}
      {photoLines.map(([testId, label, ids]) =>
        ids.length > 0 ? (
          <p key={testId} data-testid={testId} className="break-words text-xs">
            <span className="text-muted-foreground">{label}: </span>
            <Photos ids={ids} conversationId={conversationId} />
          </p>
        ) : null,
      )}
    </>
  );
}
