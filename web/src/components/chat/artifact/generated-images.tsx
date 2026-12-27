"use client";

import Link from "next/link";
import { useState } from "react";
import { cn } from "cn";
import { LINK_CLASS } from "@/lib/link-class";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { imageTitle } from "@/lib/artifact-name";
import { describeVaultFailure, vaultArtifact } from "@/lib/artifact-vault-api";
import type { MessageArtifact } from "@/components/chat/message-types";
import { ArtifactVaultStatus } from "./artifact-vault-status";
import { ReplyPress } from "@/components/chat/reply-menu";
import { PhotoViewer } from "@/components/media/photo-viewer";
import {
  closePhoto,
  forgetPhoto,
  openPhoto,
  useOpenPhoto,
} from "@/components/media/open-photo";

/** 대화 결과물 폴더 안의 그림을 웹 서버 라우트로 받는 주소다. 조각마다 따로 싼다. */
function imageUrl(conversationId: string, path: string): string {
  return `/api/chat/conversations/${conversationId}/files/${path.split("/").map(encodeURIComponent).join("/")}`;
}

function extensionOf(path: string): string {
  const dot = path.lastIndexOf(".");
  return dot < 0 ? "" : path.slice(dot);
}

/** 보이는 글만 퍼센트 인코딩을 푼다. 사용자가 보낸 주소에 가깝게 보이고, 링크 주소는 받은 그대로 둔다. 풀지 못하면 그대로 보인다. */
function readableLink(link: string): string {
  try {
    return decodeURI(link);
  } catch {
    return link;
  }
}

/**
 * 접힌 채 있다가 누르면 비서가 이미지 도구에 넘긴 지시문과 참고한 링크를 보인다. 둘 다 없으면 그리지 않는다.
 * 링크는 새 창으로 열고 이 화면의 정보를 넘기지 않는다. `https://` 로 시작하지 않는 값은 링크로 만들지 않는다.
 * 비서가 웹에서 찾은 링크에는 「비서가 찾음」 을 붙인다. 사용자가 보낸 링크에는 붙이지 않는다.
 */
function PromptDetails({
  prompt,
  sourceLinks,
  foundSourceLinks,
}: {
  prompt?: string | null;
  sourceLinks?: string[];
  foundSourceLinks?: string[];
}) {
  const links = sourceLinks ?? [];
  const found = new Set(foundSourceLinks ?? []);
  if (!prompt && links.length === 0) return null;
  return (
    <details data-testid="generated-image-prompt" className="mt-1 text-xs">
      <summary className="touch-area cursor-pointer text-muted-foreground underline-offset-4 hover:underline">
        그림 지시문 보기
      </summary>
      {prompt ? (
        <p className="mt-1 whitespace-pre-wrap break-words rounded-md bg-muted p-2 leading-5">
          {prompt}
        </p>
      ) : null}
      {links.length > 0 ? (
        <div
          data-testid="generated-image-source-links"
          className="mt-1 rounded-md bg-muted p-2 leading-5"
        >
          <p className="text-muted-foreground">참고한 링크</p>
          <ul className="mt-0.5">
            {links.map((link, index) => (
              <li
                key={`${index}-${link}`}
                className="flex min-h-11 items-center break-all"
              >
                {link.startsWith("https://") ? (
                  <a
                    href={link}
                    target="_blank"
                    rel="noopener noreferrer"
                    className={cn(LINK_CLASS, "touch-area")}
                  >
                    {readableLink(link)}
                  </a>
                ) : (
                  link
                )}
                {found.has(link) ? (
                  <Badge
                    variant="outline"
                    data-testid="generated-image-found-link"
                    className="ml-1 align-middle"
                  >
                    비서가 찾음
                  </Badge>
                ) : null}
              </li>
            ))}
          </ul>
        </div>
      ) : null}
    </details>
  );
}

/** 크게 보기 화면의 「보관」 단추다. 보관본이 없는 그림에만 그린다. 보관하면 「내 파일」 에 남는다. */
function KeepButton({
  conversationId,
  path,
  kept,
  onKept,
}: {
  conversationId: string;
  path: string;
  /** 이 화면에서 이미 보관했다. 크게 보기를 닫았다 열어도 단추를 다시 보이지 않는다 */
  kept: boolean;
  onKept(): void;
}) {
  const [state, setState] = useState<"idle" | "busy">("idle");
  const [message, setMessage] = useState<string | null>(null);

  async function keep() {
    setState("busy");
    setMessage(null);
    try {
      const response = await vaultArtifact(conversationId, path);
      if (!response.ok) {
        setMessage(await describeVaultFailure(response));
        setState("idle");
        return;
      }
      setState("idle");
      onKept();
    } catch {
      setMessage("보관하지 못했어요. 다시 시도해 주세요.");
      setState("idle");
    }
  }

  if (kept)
    return (
      <span
        data-testid="generated-image-kept"
        className="text-xs text-muted-foreground"
      >
        보관했어요
      </span>
    );
  return (
    <>
      <Button
        variant="outline"
        size="sm"
        loading={state === "busy"}
        loadingText="보관하는 중…"
        onClick={() => void keep()}
      >
        보관
      </Button>
      {message ? (
        <span role="alert" className="text-xs text-destructive">
          {message}
        </span>
      ) : null}
    </>
  );
}

/**
 * 큰 보기의 대화 단추다. 「답장」, 보관본이 있으면 「내 파일에서 보기」, 없으면 「보관」 이다(스펙 workspace REQ27).
 * 「내 파일에서 보기」 는 큰 보기가 넣은 이력 칸을 덮어 뒤로 가기 한 번이 대화로 돌아오게 한다.
 */
function ViewerActions({
  image,
  conversationId,
  kept,
  onKept,
  onReply,
}: {
  image: MessageArtifact;
  conversationId: string;
  kept: boolean;
  onKept(path: string): void;
  onReply?(path: string): void;
}) {
  return (
    <>
      {onReply ? (
        <Button variant="outline" size="sm" onClick={() => onReply(image.path)}>
          답장
        </Button>
      ) : null}
      {image.vaultItemId ? (
        <Link
          href={`/files?item=${image.vaultItemId}`}
          replace
          onClick={(event) => {
            // 새 탭으로 열면 이 화면에 남으므로 보기를 잊지 않는다.
            if (!event.metaKey && !event.ctrlKey && !event.shiftKey)
              forgetPhoto();
          }}
          className={cn(LINK_CLASS, "touch-area px-1 text-xs")}
        >
          내 파일에서 보기
        </Link>
      ) : image.autoVault === "PENDING" ||
        image.autoVault === "RUNNING" ? null : (
        <KeepButton
          key={image.path}
          conversationId={conversationId}
          path={image.path}
          kept={kept}
          onKept={() => onKept(image.path)}
        />
      )}
    </>
  );
}

/**
 * 답 안에 비서가 만든 그림을 그린다(스펙 generated-image REQ1~REQ3, REQ5, REQ7, REQ9).
 *
 * <p>그림은 만든 순서대로 나란히 보이고, 누르면 화면 가득 크게 보인다. 크게 보기에는 제목과 「내려받기」, 지시문, 보관 상태가 있다.
 * 보관 기간이 지나 원본이 지워진 그림은 안내와, 보관본이 있으면 「내 파일에서 보기」 를 보인다. 지시문은 그대로 남는다.
 */
export function GeneratedImages({
  images,
  conversationId,
  messageId,
  onReply,
  copyText = "",
}: {
  images: MessageArtifact[];
  conversationId: string | null;
  /** 저장한 답의 번호다. 아직 저장하지 않은 답이면 자동 보관 상태를 그리지 않는다 */
  messageId: number | string;
  /** 그림 한 장을 집는다(스펙 chat-reference REQ1, REQ2). 크게 보기의 「답장」 과 휴대폰의 길게 누르기다 */
  onReply?(path: string): void;
  /** 길게 누르기 메뉴의 「복사」 가 복사할 답 글이다(스펙 chat-reference REQ3) */
  copyText?: string;
}) {
  // 열린 그림은 답 밖에 둔다. 답이 끝나 임시 메시지가 저장된 메시지로 바뀌어도 보기가 닫히지 않는다. 그림 경로는 그대로다.
  // 답이 도는 동안 그림이 뒤에 더해져도 묶음이 바뀌지 않게 첫 그림의 경로로 묶음을 가린다.
  const scope = `generated:${conversationId}:${images[0]?.path ?? ""}`;
  const openPath = useOpenPhoto(scope);
  // 메시지를 다시 읽기 전에는 보관본 번호가 오지 않는다. 그동안 보관한 그림을 기억한다.
  const [keptPaths, setKeptPaths] = useState<string[]>([]);
  // 큰 보기에서는 이 답의 볼 수 있는 그림끼리 넘긴다. 보관 기간이 지난 그림은 건너뛴다(스펙 workspace DECISION38, DECISION46).
  const visible = images.filter((image) => !image.deleted);
  const openIndex = visible.findIndex((image) => image.path === openPath);
  if (images.length === 0 || conversationId === null) return null;
  return (
    <div
      data-testid="generated-images"
      className="mt-2 grid gap-3 sm:grid-cols-2"
    >
      {images.map((image) => {
        const title = imageTitle(image.path);
        return (
          <figure
            key={image.path}
            data-testid="generated-image"
            className="min-w-0"
          >
            {image.deleted ? (
              <div className="rounded-md border border-border p-3 text-sm text-muted-foreground">
                <p className="font-medium text-foreground">{title}</p>
                <p>보관 기간이 지나 대화에서는 볼 수 없어요.</p>
                {image.vaultItemId ? (
                  <Link
                    href={`/files?item=${image.vaultItemId}`}
                    className={cn(
                      LINK_CLASS,
                      "inline-flex min-h-11 items-center",
                    )}
                  >
                    내 파일에서 보기
                  </Link>
                ) : null}
              </div>
            ) : (
              <ReplyPress
                onReply={onReply ? () => onReply(image.path) : undefined}
                copyText={copyText}
              >
                <button
                  type="button"
                  onClick={() => openPhoto(scope, image.path)}
                  aria-label={`${title} 크게 보기`}
                  className="block w-full overflow-hidden rounded-md border border-border"
                >
                  {/* eslint-disable-next-line @next/next/no-img-element -- 결과물 주소는 로그인 쿠키로 받는 내부 주소라 next/image 최적화를 거치지 않는다 */}
                  <img
                    src={imageUrl(conversationId, image.path)}
                    alt={title}
                    loading="lazy"
                    className="h-auto w-full"
                  />
                </button>
              </ReplyPress>
            )}
            <figcaption className="mt-1 flex min-w-0 flex-wrap items-center gap-2 text-xs text-muted-foreground">
              {image.deleted ? null : (
                <span className="min-w-0 truncate">{title}</span>
              )}
              {typeof messageId === "number" ? (
                <ArtifactVaultStatus
                  conversationId={conversationId}
                  messageId={messageId}
                  path={image.path}
                  state={image.autoVault ?? null}
                  error={image.autoVaultError ?? null}
                />
              ) : null}
            </figcaption>
            <PromptDetails
              prompt={image.prompt}
              sourceLinks={image.sourceLinks}
              foundSourceLinks={image.foundSourceLinks}
            />
          </figure>
        );
      })}
      {openIndex >= 0 ? (
        <PhotoViewer
          testId="generated-image-viewer"
          closeLabel="크게 보기 닫기"
          photos={visible.map((image) => ({
            key: image.path,
            src: imageUrl(conversationId, image.path),
            title: imageTitle(image.path),
            downloadHref: imageUrl(conversationId, image.path),
            downloadName: `${imageTitle(image.path)}${extensionOf(image.path)}`,
          }))}
          index={openIndex}
          onIndexChange={(next) => openPhoto(scope, visible[next].path)}
          onClose={closePhoto}
          actions={
            <ViewerActions
              image={visible[openIndex]}
              conversationId={conversationId}
              kept={keptPaths.includes(visible[openIndex].path)}
              onKept={(path) => setKeptPaths((paths) => [...paths, path])}
              onReply={
                onReply
                  ? (path) => {
                      closePhoto();
                      onReply(path);
                    }
                  : undefined
              }
            />
          }
          details={
            <PromptDetails
              prompt={visible[openIndex].prompt}
              sourceLinks={visible[openIndex].sourceLinks}
              foundSourceLinks={visible[openIndex].foundSourceLinks}
            />
          }
        />
      ) : null}
    </div>
  );
}
