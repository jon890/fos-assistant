import { describe, expect, test } from "bun:test";
import { extractPageLinks } from "./page.js";

describe("페이지 읽을거리 어댑터", () => {
  test("같은 호스트의 본문 링크만 등록 순서대로 수집한다", () => {
    const html = `
      <nav><a href="/">Home</a></nav>
      <a href="/posts/one"><strong>분산 시스템 장애 복구기</strong></a>
      <a href="https://outside.example/posts/two">외부 글</a>
      <a href="/posts/three">데이터 파이프라인 운영 개선</a>
    `;
    expect(extractPageLinks(html, "https://example.com/blog", 8)).toEqual([
      {
        title: "분산 시스템 장애 복구기",
        url: "https://example.com/posts/one",
        published: "",
        kind: "page-link",
      },
      {
        title: "데이터 파이프라인 운영 개선",
        url: "https://example.com/posts/three",
        published: "",
        kind: "page-link",
      },
    ]);
  });

  test("카드 링크에서는 설명 대신 제목 요소를 사용한다", () => {
    const html = `
      <a href="/research/multiagent">
        <span>Aug 13, 2026</span>
        <h3>Patterns and problems in emerging multiagent systems</h3>
        <p>긴 연구 설명</p>
      </a>
    `;
    expect(
      extractPageLinks(html, "https://example.com/research", 8)[0]?.title,
    ).toBe("Patterns and problems in emerging multiagent systems");
  });

  test("제목 클래스가 있는 목록에서는 날짜와 분류를 제외한다", () => {
    const html = `
      <a href="/research/multiagent">
        <time>Aug 13, 2026</time>
        <span class="publication-subject">Frontier Red Team</span>
        <span class="publication-title">Patterns and problems in emerging multiagent systems</span>
      </a>
    `;
    expect(
      extractPageLinks(html, "https://example.com/research", 8)[0]?.title,
    ).toBe("Patterns and problems in emerging multiagent systems");
  });

  test("같은 주소에서 제목 뒤에 오는 Read 단추 글자는 제목으로 쓰지 않는다", () => {
    const html = `
      <a href="/posts/one">분산 시스템 장애 복구기</a>
      <a href="/posts/one?utm_source=card">Read</a>
    `;
    expect(
      extractPageLinks(html, "https://example.com/blog", 8).map(
        (link) => link.title,
      ),
    ).toEqual(["분산 시스템 장애 복구기"]);
  });

  test("단추가 먼저 나오거나 더 길어도 머리글 안의 링크를 제목으로 남긴다", () => {
    const html = `
      <a href="/posts/one">Read</a>
      <h2><a href="/posts/one">장애 복구기</a></h2>
      <h3><a href="/posts/two">캐시 설계</a></h3>
      <a href="/posts/two">Read the full article</a>
    `;
    expect(
      extractPageLinks(html, "https://example.com/blog", 8).map(
        (link) => link.title,
      ),
    ).toEqual(["장애 복구기", "캐시 설계"]);
  });

  test("후보 수를 채운 뒤에 나오는 제목 링크도 제목으로 남긴다", () => {
    const html = `
      <a href="/posts/one">Read</a>
      <a href="/posts/two">Read</a>
      <a href="/posts/one">분산 시스템 장애 복구기</a>
    `;
    expect(extractPageLinks(html, "https://example.com/blog", 1)).toMatchObject(
      [{ title: "분산 시스템 장애 복구기" }],
    );
  });

  test("title 클래스로 찾은 제목은 더 긴 단추 글자에 밀리지 않는다", () => {
    const html = `
      <a href="/posts/one">Read the full article</a>
      <a href="/posts/one"><span class="post-title">캐시 설계</span></a>
      <a href="/posts/one">Continue reading this article</a>
    `;
    expect(extractPageLinks(html, "https://example.com/blog", 8)).toMatchObject(
      [{ title: "캐시 설계" }],
    );
  });
});
