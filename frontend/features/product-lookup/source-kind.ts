// 저장된 출처 URL의 표시 종류. 표시에만 쓰며 수집 허용 여부와 관계없다.
export type SourceKind = "VIDEO" | "BLOG" | "OFFICIAL_STORE" | "WEB";

const videoHosts = ["youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be", "vimeo.com", "www.vimeo.com"];
const blogHosts = ["blog.naver.com", "m.blog.naver.com", "medium.com"];

export function sourceKindOf(url: string): SourceKind {
  try {
    const host = new URL(url).hostname;
    if (videoHosts.includes(host)) return "VIDEO";
    if (blogHosts.includes(host) || host.endsWith(".tistory.com")) return "BLOG";
  } catch { /* 저장된 출처의 표시만 수행한다. */ }
  return "WEB";
}

export function sourceKindTitle(kind: SourceKind): string {
  return kind === "VIDEO" ? "영상" : kind === "BLOG" ? "블로그" : kind === "OFFICIAL_STORE" ? "공식 판매처" : "웹페이지";
}
