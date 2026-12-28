// contract/openapi.yaml ile aynı tipler ve haberler bölümünün isteği.
import { SignedOut } from './api';
import { requestHeaders } from './diary';

export type NewsKind = 'world' | 'research' | 'post';
export type Topic = 'daily' | 'technology' | 'sport' | 'food' | 'advocacy' | 'podcast';
export type LinkKind = 'blog' | 'youtube' | 'instagram' | 'tiktok' | 'facebook';
export interface NewsItem { kind: NewsKind; title: string; url: string; source: string; lang?: string; at: string; video: boolean }
export interface Creator { id: string; name: string; lang: string; topics: Topic[]; links: { kind: LinkKind; url: string }[] }
export interface NewsView { service: 'none' | 'test' | 'live'; youtube: boolean; items: NewsItem[]; failed: NewsKind[]; creators: Creator[] }

export async function fetchNews(signal?: AbortSignal): Promise<NewsView> {
  const response = await fetch('/api/v1/news', { signal, headers: requestHeaders() });
  if (response.status === 401) throw new SignedOut();
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response.json();
}
