/**
 * 滚动文本（marquee）纯逻辑：与框架/DOM 解耦，便于单测与复用。
 *
 * 设计要点：
 * - 只有内容实际宽于可用视口（+ 容差）才滚动；短文本保持静态，不生成副本。
 * - cycle（默认）：双副本循环；位移 = contentWidth + gap。每轮开头先停在起点
 *   （显示开头若干字），再缓慢滚到第二份副本对齐起点（画面再次显示开头），
 *   然后重新停住开始下一轮。暂停占周期的 25%。
 * - loop：双副本 + 间距，位移 distance = contentWidth + gap，可无缝循环。
 * - bounce：在 0 与 -(contentWidth - viewportWidth) 之间往返，位移距离不包含 gap。
 * - 时长 = 位移距离 / 速度，并夹在 [minDurationMs, maxDurationMs] 内，避免极短/极长周期。
 * - prefers-reduced-motion 的读取放在独立函数，组件可按 respectReducedMotion 决定是否采用。
 */

export type MarqueeMode = 'cycle' | 'loop' | 'bounce';

/** cycle 模式：每轮开头停在起点的时长占总周期比例（与 CSS 关键帧 25% 对应）。 */
export const MARQUEE_CYCLE_PAUSE_SHARE = 0.25;

export const MARQUEE_DEFAULTS = {
  /** 滚动速度（CSS 像素/秒） */
  speed: 16,
  /** cycle/loop 模式下两份文本之间的间距（px） */
  gap: 16,
  mode: 'cycle' as MarqueeMode,
  /** 首次开始滚动前的停顿（ms） */
  delay: 1200,
  /** 溢出判定容差（px），吸收亚像素/取整误差 */
  tolerance: 1,
  minDurationMs: 2200,
  maxDurationMs: 30000,
} as const;

export interface MarqueeMetricsInput {
  contentWidth: number;
  viewportWidth: number;
  speed?: number;
  gap?: number;
  mode?: MarqueeMode;
  delay?: number;
  tolerance?: number;
  minDurationMs?: number;
  maxDurationMs?: number;
}

export interface MarqueeMetrics {
  /** 内容是否宽于可用视口（与是否滚动无关；reduced-motion 下仍可据此给 ellipsis/title） */
  overflowing: boolean;
  /** 一轮动画的位移距离（px）；不溢出时为 0 */
  distance: number;
  /** 一轮动画总时长（ms，含开头停顿）；不溢出时为 0 */
  durationMs: number;
  /** 纯滚动时长（ms）；cycle 模式下 durationMs = 滚动 + 停顿 */
  scrollMs: number;
  /** 每轮开头停在起点的时长（ms）；仅 cycle 模式 >0 */
  pauseMs: number;
  /** 首次滚动前延迟（ms） */
  delayMs: number;
  mode: MarqueeMode;
  speed: number;
  gap: number;
  contentWidth: number;
  viewportWidth: number;
}

export function clampNumber(value: number, min: number, max: number): number {
  if (!Number.isFinite(value)) return min;
  return Math.min(max, Math.max(min, value));
}

/**
 * 是否溢出：内容宽 > 视口宽 + 容差。
 * 任一边不可用（<=0/NaN，例如元素 display:none）时返回 false，避免隐藏元素误滚动。
 */
export function isOverflowing(
  contentWidth: number,
  viewportWidth: number,
  tolerance: number = MARQUEE_DEFAULTS.tolerance,
): boolean {
  if (!Number.isFinite(contentWidth) || !Number.isFinite(viewportWidth)) return false;
  if (contentWidth <= 0 || viewportWidth <= 0) return false;
  return contentWidth > viewportWidth + Math.max(0, tolerance);
}

/** 根据实测宽高与配置计算动画参数（纯函数，不读写 DOM）。 */
export function computeMarqueeMetrics(input: MarqueeMetricsInput): MarqueeMetrics {
  const speed = clampNumber(input.speed ?? MARQUEE_DEFAULTS.speed, 4, 400);
  const gap = Math.max(0, Number.isFinite(input.gap) ? (input.gap as number) : MARQUEE_DEFAULTS.gap);
  const mode: MarqueeMode =
    input.mode === 'bounce' ? 'bounce' : input.mode === 'loop' ? 'loop' : 'cycle';
  const delayMs = Math.max(0, Number.isFinite(input.delay) ? (input.delay as number) : MARQUEE_DEFAULTS.delay);
  const tolerance = Math.max(
    0,
    Number.isFinite(input.tolerance) ? (input.tolerance as number) : MARQUEE_DEFAULTS.tolerance,
  );
  const minDurationMs = clampNumber(
    input.minDurationMs ?? MARQUEE_DEFAULTS.minDurationMs,
    100,
    60000,
  );
  const maxDurationMs = Math.max(
    minDurationMs,
    clampNumber(input.maxDurationMs ?? MARQUEE_DEFAULTS.maxDurationMs, 1000, 120000),
  );
  const contentWidth = Math.max(0, Number.isFinite(input.contentWidth) ? input.contentWidth : 0);
  const viewportWidth = Math.max(0, Number.isFinite(input.viewportWidth) ? input.viewportWidth : 0);

  const overflowing = isOverflowing(contentWidth, viewportWidth, tolerance);
  if (!overflowing) {
    return {
      overflowing: false,
      distance: 0,
      durationMs: 0,
      scrollMs: 0,
      pauseMs: 0,
      delayMs,
      mode,
      speed,
      gap,
      contentWidth,
      viewportWidth,
    };
  }

  // cycle：双副本循环；滚到第二份副本对齐起点（画面再次显示开头）后停住；
  // loop：需要把第二份副本滚到起点，位移 = 内容宽 + 间距；
  // bounce：只需把末尾滚入视口，位移 = 内容宽 - 视口宽。
  const rawDistance =
    mode === 'bounce'
      ? contentWidth - viewportWidth
      : contentWidth + gap;
  const distance = Math.max(1, rawDistance);
  // cycle 总时长上限 maxDurationMs；滚动占 75%，开头停顿占 25%（与 CSS 关键帧一致）。
  // loop/bounce 无停顿，仍按 maxDurationMs 上限。
  const scrollLimit =
    mode === 'cycle'
      ? Math.max(minDurationMs, maxDurationMs * (1 - MARQUEE_CYCLE_PAUSE_SHARE))
      : maxDurationMs;
  const scrollMs = clampNumber((distance / speed) * 1000, minDurationMs, scrollLimit);
  const pauseMs =
    mode === 'cycle'
      ? Math.round((scrollMs * MARQUEE_CYCLE_PAUSE_SHARE) / (1 - MARQUEE_CYCLE_PAUSE_SHARE))
      : 0;
  const durationMs = scrollMs + pauseMs;

  return {
    overflowing: true,
    distance,
    durationMs,
    scrollMs,
    pauseMs,
    delayMs,
    mode,
    speed,
    gap,
    contentWidth,
    viewportWidth,
  };
}

/** 读取系统“减少动态效果”偏好；非浏览器环境返回 false。 */
export function prefersReducedMotion(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false;
  try {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  } catch {
    return false;
  }
}
