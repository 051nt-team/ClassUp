export const REPO_URL = 'https://github.com/051nt-team/ClassUp';
export const RELEASES_API_URL =
  'https://api.github.com/repos/051nt-team/ClassUp/releases/latest';
export const RELEASES_PAGE_URL = `${REPO_URL}/releases`;
export const UPDATE_CACHE_KEY = 'classup.update.v1';
export const AUTO_CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000;
/**
 * 备用下载途径（蓝奏云）。
 * 只作为「检测到更新后」的备用下载入口，不参与版本检测：
 * 蓝奏云是网页分享页，没有稳定的公开版本 API，无法可靠地自动比较版本。
 * 链接或提取码变化时改这里并重新发版即可；打开前会经过白名单校验。
 */
export const FALLBACK_UPDATE = {
  label: '备用下载（蓝奏云）',
  url: 'https://wwbng.lanzouq.com/b01jtn2dhg',
  password: '7fhg',
} as const;
const MAX_RELEASE_BODY_LENGTH = 6000;
const FETCH_TIMEOUT_MS = 12_000;

export interface UpdateRelease {
  tagName: string;
  /** 去掉前缀后的数字版本，例如 1.2.0 */
  version: string;
  name: string;
  body: string;
  htmlUrl: string;
  /** Release 中第一个 .apk 资产的下载地址；没有则为 null */
  apkUrl: string | null;
  publishedAt: string;
}

export interface UpdateCheckResult {
  release: UpdateRelease;
  hasUpdate: boolean;
  currentVersion: string;
}

export interface UpdateCache {
  lastCheckedAt?: number;
  dismissedVersion?: string;
}

/** 从 tag/版本文本中提取数字版本，例如 "v1.2.0" → [1, 2, 0] */
export function parseVersion(value: string): number[] | null {
  if (typeof value !== 'string') return null;
  const match = /(?:^|[^\d])(\d+(?:\.\d+)*)/.exec(value.trim());
  if (!match) return null;
  const parts = match[1].split('.').map((part) => Number(part));
  if (!parts.length || parts.some((part) => !Number.isFinite(part))) {
    return null;
  }
  return parts;
}

/** 比较两个版本；无法解析时返回 0 */
export function compareVersions(left: string, right: string): number {
  const a = parseVersion(left);
  const b = parseVersion(right);
  if (!a || !b) return 0;
  const length = Math.max(a.length, b.length);
  for (let i = 0; i < length; i += 1) {
    const x = a[i] ?? 0;
    const y = b[i] ?? 0;
    if (x !== y) return x > y ? 1 : -1;
  }
  return 0;
}

/** 最新版本是否高于当前版本 */
export function isNewerVersion(latest: string, current: string): boolean {
  if (!parseVersion(latest) || !parseVersion(current)) return false;
  return compareVersions(latest, current) > 0;
}

export function isAllowedGithubUrl(value: unknown): value is string {
  return (
    typeof value === 'string' &&
    /^https:\/\/github\.com\/[^\s]+$/i.test(value)
  );
}

/** 只允许打开配置里这一条备用下载地址，不接受接口或其他来源传入的任意链接 */
export function isAllowedFallbackUpdateUrl(value: unknown): value is string {
  return value === FALLBACK_UPDATE.url;
}

/** 检测更新相关的外部链接白名单：GitHub 页面 + 固定蓝奏云备用地址 */
export function isAllowedUpdateUrl(value: unknown): value is string {
  return isAllowedGithubUrl(value) || isAllowedFallbackUpdateUrl(value);
}

/** 把 GitHub Releases API 的 JSON 规范化为前端需要的数据 */
export function releaseFromGitHub(raw: unknown): UpdateRelease {
  if (typeof raw !== 'object' || raw === null) {
    throw new Error('版本信息格式异常');
  }
  const data = raw as Record<string, unknown>;
  const tagName = typeof data.tag_name === 'string' ? data.tag_name.trim() : '';
  const versionParts = parseVersion(tagName);
  if (!tagName || !versionParts) {
    throw new Error('版本信息中的版本号无法识别');
  }

  const assets = Array.isArray(data.assets) ? data.assets : [];
  let apkUrl: string | null = null;
  for (const asset of assets) {
    if (typeof asset !== 'object' || asset === null) continue;
    const item = asset as Record<string, unknown>;
    if (
      typeof item.name === 'string' &&
      item.name.toLowerCase().endsWith('.apk') &&
      isAllowedGithubUrl(item.browser_download_url)
    ) {
      apkUrl = item.browser_download_url;
      break;
    }
  }

  const name =
    typeof data.name === 'string' && data.name.trim()
      ? data.name.trim()
      : tagName;
  const body =
    typeof data.body === 'string'
      ? data.body.trim().slice(0, MAX_RELEASE_BODY_LENGTH)
      : '';
  const publishedAt =
    typeof data.published_at === 'string' ? data.published_at : '';
  const htmlUrl = isAllowedGithubUrl(data.html_url)
    ? data.html_url
    : RELEASES_PAGE_URL;

  return {
    tagName,
    version: versionParts.join('.'),
    name,
    body,
    htmlUrl,
    apkUrl,
    publishedAt,
  };
}

/**
 * 获取 GitHub 最新正式 Release。
 * 只读取公开仓库信息，不发送任何用户数据；`fetcher` 用于测试注入。
 */
export async function fetchLatestRelease(
  fetcher: typeof fetch = fetch,
): Promise<UpdateRelease> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), FETCH_TIMEOUT_MS);
  let response: Response;
  try {
    response = await fetcher(RELEASES_API_URL, {
      headers: { Accept: 'application/vnd.github+json' },
      cache: 'no-store',
      signal: controller.signal,
    });
  } catch (err) {
    if (err instanceof Error && err.name === 'AbortError') {
      throw new Error('检查更新超时，请稍后重试');
    }
    throw new Error('无法连接 GitHub，请检查网络后重试');
  } finally {
    clearTimeout(timer);
  }

  if (response.status === 404) throw new Error('暂未找到已发布的版本');
  if (response.status === 403 || response.status === 429) {
    throw new Error('GitHub 请求过于频繁，请稍后再试');
  }
  if (!response.ok) {
    throw new Error(`检查更新失败（HTTP ${response.status}）`);
  }

  let payload: unknown;
  try {
    payload = await response.json();
  } catch {
    throw new Error('版本信息解析失败');
  }
  return releaseFromGitHub(payload);
}

/** 检查是否有比当前版本更新的 Release */
export async function checkForUpdate(
  currentVersion: string,
  fetcher: typeof fetch = fetch,
): Promise<UpdateCheckResult> {
  const release = await fetchLatestRelease(fetcher);
  return {
    release,
    hasUpdate: isNewerVersion(release.version, currentVersion),
    currentVersion,
  };
}

export function loadUpdateCache(): UpdateCache {
  try {
    const raw = localStorage.getItem(UPDATE_CACHE_KEY);
    if (!raw) return {};
    const data: unknown = JSON.parse(raw);
    if (typeof data !== 'object' || data === null) return {};
    const source = data as Record<string, unknown>;
    const cache: UpdateCache = {};
    if (
      typeof source.lastCheckedAt === 'number' &&
      Number.isFinite(source.lastCheckedAt) &&
      source.lastCheckedAt > 0
    ) {
      cache.lastCheckedAt = source.lastCheckedAt;
    }
    if (
      typeof source.dismissedVersion === 'string' &&
      source.dismissedVersion
    ) {
      cache.dismissedVersion = source.dismissedVersion;
    }
    return cache;
  } catch {
    return {};
  }
}

export function saveUpdateCache(cache: UpdateCache): void {
  try {
    localStorage.setItem(UPDATE_CACHE_KEY, JSON.stringify(cache));
  } catch {
    // 本地存储不可用时忽略，不影响检查更新
  }
}

/** 启动/回前台时是否应该自动检查（每 24 小时最多一次） */
export function shouldAutoCheck(cache: UpdateCache, now = Date.now()): boolean {
  return (
    !cache.lastCheckedAt ||
    now - cache.lastCheckedAt >= AUTO_CHECK_INTERVAL_MS
  );
}
