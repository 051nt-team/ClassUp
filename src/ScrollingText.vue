<script setup lang="ts">
/**
 * ScrollingText：单行文本溢出时自动滚动的可复用组件（零第三方依赖）。
 *
 * 特点：
 * - 仅在内容实际宽于可用视口时启用；短文本保持静态（不复制、不启动动画）。
 * - 始终单行（nowrap），字号/行高/字重/颜色继承宿主（如 `.course strong`），不改变行高、不产生布局跳动。
 * - cycle（默认）：双副本循环；每轮开头停在起点约 25% 周期（显示开头若干字），
 *   然后缓慢滚到第二份副本对齐起点（画面再次显示开头），再停住开始下一轮；
 *   loop 模式：两份副本 + 间距无缝循环（无停顿）；bounce 模式：在起点/终点间往返。
 * - 只有第一份副本进入无障碍树，克隆副本 aria-hidden 且 pointer-events:none，不重复朗读、不挡点击。
 * - 溢出时 title 暴露完整文本；prefers-reduced-motion 下停止滚动，保留省略号与 title。
 * - ResizeObserver + document.fonts 重新测量；元素隐藏（width=0）时跳过；卸载时清理全部监听。
 *
 * 用法：
 *   <ScrollingText tag="strong" :text="course.name" />
 *   <ScrollingText :text="room" :speed="32" :delay="900" mode="loop" />
 * 根元素即滚动容器，可直接承接父级 class/样式（如 `.today-next-title strong`、`.course-state`）。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { MARQUEE_DEFAULTS, computeMarqueeMetrics, prefersReducedMotion } from './marquee';
import type { MarqueeMode } from './marquee';

const props = withDefaults(
  defineProps<{
    text: string;
    /** 根元素标签：默认 span；周课表课名可传 strong 以复用 `.course strong` 样式 */
    tag?: string;
    /** 滚动速度（px/s），默认 28 */
    speed?: number;
    /** cycle/loop 模式下两份文本间距（px） */
    gap?: number;
    /** 首次开始滚动前停顿（ms） */
    delay?: number;
    /** cycle：每轮开头停在起点再滚到第二份对齐（默认）；loop：无缝循环；bounce：往返 */
    mode?: MarqueeMode;
    /** 鼠标悬停时暂停（触摸不触发） */
    pauseOnHover?: boolean;
    /** 按住时暂停 */
    pauseOnPress?: boolean;
    /** 根元素或内部获得焦点时暂停（根节点通常不可聚焦，保留给可聚焦场景） */
    pauseOnFocus?: boolean;
    /** 跟随系统“减少动态效果”偏好（默认 true） */
    respectReducedMotion?: boolean;
    /** 离开视口/被隐藏时暂停（默认 true） */
    pauseOffscreen?: boolean;
    /** 溢出判定容差（px） */
    tolerance?: number;
    minDurationMs?: number;
    maxDurationMs?: number;
    /** 外部控制暂停（如页面切换、拖拽中） */
    paused?: boolean;
    /** 是否允许滚动；false 时始终静止（课表「不动」模式） */
    animated?: boolean;
    /** 静止时最多显示的行数；>1 时允许换行并用 line-clamp 截断 */
    lines?: number;
  }>(),
  {
    tag: 'span',
    speed: MARQUEE_DEFAULTS.speed,
    gap: MARQUEE_DEFAULTS.gap,
    delay: MARQUEE_DEFAULTS.delay,
    mode: MARQUEE_DEFAULTS.mode,
    pauseOnHover: true,
    pauseOnPress: true,
    pauseOnFocus: true,
    respectReducedMotion: true,
    pauseOffscreen: true,
    tolerance: MARQUEE_DEFAULTS.tolerance,
    minDurationMs: MARQUEE_DEFAULTS.minDurationMs,
    maxDurationMs: MARQUEE_DEFAULTS.maxDurationMs,
    paused: false,
    animated: true,
    lines: 1,
  },
);

const rootEl = ref<HTMLElement | null>(null);
const copyEl = ref<HTMLElement | null>(null);

const contentWidth = ref(0);
const viewportWidth = ref(0);
const reducedMotion = ref(false);
const hoverPaused = ref(false);
const pressPaused = ref(false);
const focusPaused = ref(false);
const offscreenPaused = ref(false);
const measured = ref(false);

let resizeObserver: ResizeObserver | null = null;
let intersectionObserver: IntersectionObserver | null = null;
let motionQuery: MediaQueryList | null = null;
let disposed = false;
let measureRaf = 0;

const metrics = computed(() =>
  computeMarqueeMetrics({
    contentWidth: contentWidth.value,
    viewportWidth: viewportWidth.value,
    speed: props.speed,
    gap: props.gap,
    mode: props.mode,
    delay: props.delay,
    tolerance: props.tolerance,
    minDurationMs: props.minDurationMs,
    maxDurationMs: props.maxDurationMs,
  }),
);

const reduced = computed(() => props.respectReducedMotion && reducedMotion.value);
const overflowing = computed(() => metrics.value.overflowing);
const scrolling = computed(() => props.animated && overflowing.value && !reduced.value);
const multiline = computed(() => !scrolling.value && props.lines > 1);
const paused = computed(
  () =>
    props.paused ||
    (props.pauseOnHover && hoverPaused.value) ||
    (props.pauseOnPress && pressPaused.value) ||
    (props.pauseOnFocus && focusPaused.value) ||
    (props.pauseOffscreen && offscreenPaused.value),
);

/** 动画重启键：仅在影响位移/时长/文本的配置变化时重挂载轨道，避免轻微视口变化导致从头滚动。 */
const runKey = computed(() => {
  const m = metrics.value;
  return [
    props.mode,
    props.text,
    Math.round(m.contentWidth),
    Math.round(m.distance),
    Math.round(m.durationMs),
    Math.round(m.gap),
  ].join('|');
});

const trackStyle = computed(() => ({
  '--marquee-distance': `${metrics.value.distance}px`,
  '--marquee-duration': `${metrics.value.durationMs}ms`,
  '--marquee-delay': `${metrics.value.delayMs}ms`,
  '--marquee-gap': `${metrics.value.gap}px`,
}));

/**
 * 测量内容宽与可用宽。
 * - 可用宽 = 根元素 clientWidth - 左右 padding（兼容 `.has-sticker strong{padding-right}` 等）。
 * - 内容宽 = 第一份副本的 scrollWidth（副本静态时被 max-width:100% 截断并显示省略号，
 *   scrollWidth 仍是完整内容宽；滚动时副本不截断）。
 */
function measure() {
  if (disposed) return;
  const root = rootEl.value;
  const copy = copyEl.value;
  if (!root || !copy) return;
  if (typeof window === 'undefined') return;
  // 隐藏（display:none / 切页）时 clientWidth 为 0：保留旧值，等 ResizeObserver 再次触发。
  if (root.clientWidth <= 0) return;
  const style = window.getComputedStyle(root);
  const padX = (Number.parseFloat(style.paddingLeft) || 0) + (Number.parseFloat(style.paddingRight) || 0);
  const nextViewport = Math.max(0, root.clientWidth - padX);
  const nextContent = copy.scrollWidth;
  if (!Number.isFinite(nextViewport) || !Number.isFinite(nextContent)) return;
  measured.value = true;
  viewportWidth.value = nextViewport;
  contentWidth.value = nextContent;
}

function scheduleMeasure() {
  if (disposed || measureRaf) return;
  measureRaf = requestAnimationFrame(() => {
    measureRaf = 0;
    measure();
  });
}

function setupResizeObserver() {
  if (typeof ResizeObserver === 'undefined' || !rootEl.value) return;
  resizeObserver = new ResizeObserver(() => scheduleMeasure());
  resizeObserver.observe(rootEl.value);
}

function setupIntersectionObserver() {
  if (!props.pauseOffscreen || typeof IntersectionObserver === 'undefined' || !rootEl.value) return;
  intersectionObserver = new IntersectionObserver(
    (entries) => {
      const entry = entries[entries.length - 1];
      if (entry) offscreenPaused.value = !entry.isIntersecting;
    },
    { threshold: 0.01 },
  );
  intersectionObserver.observe(rootEl.value);
}

function setupMotionQuery() {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return;
  try {
    motionQuery = window.matchMedia('(prefers-reduced-motion: reduce)');
    reducedMotion.value = motionQuery.matches;
    const onChange = (event: MediaQueryListEvent) => {
      reducedMotion.value = event.matches;
    };
    if (typeof motionQuery.addEventListener === 'function') {
      motionQuery.addEventListener('change', onChange);
    } else if (typeof motionQuery.addListener === 'function') {
      motionQuery.addListener(onChange);
    }
  } catch {
    reducedMotion.value = prefersReducedMotion();
  }
}

function onFontsReady() {
  scheduleMeasure();
}

let fontsReadyPromise: Promise<unknown> | null = null;

function setupFonts() {
  if (typeof document === 'undefined' || !document.fonts) return;
  try {
    fontsReadyPromise = document.fonts.ready;
    fontsReadyPromise?.then(() => scheduleMeasure()).catch(() => {});
    document.fonts.addEventListener?.('loadingdone', onFontsReady);
  } catch {
    /* 字体 API 不可用不影响功能 */
  }
}

function releaseFonts() {
  if (typeof document === 'undefined' || !document.fonts) return;
  try {
    document.fonts.removeEventListener?.('loadingdone', onFontsReady);
  } catch {
    /* ignore */
  }
}

// ---------- 交互暂停（不拦截点击：事件只读取状态，不 preventDefault/stopPropagation） ----------
function onPointerEnter(event: PointerEvent) {
  if (props.pauseOnHover && event.pointerType === 'mouse') hoverPaused.value = true;
}
function onPointerLeave(event: PointerEvent) {
  if (event.pointerType === 'mouse') {
    hoverPaused.value = false;
    pressPaused.value = false;
  }
}
function onPointerDown() {
  if (props.pauseOnPress) pressPaused.value = true;
}
function onPointerUp() {
  pressPaused.value = false;
}
function onFocusIn() {
  if (props.pauseOnFocus) focusPaused.value = true;
}
function onFocusOut() {
  focusPaused.value = false;
}

watch(
  () => props.text,
  () => {
    void nextTick(() => {
      measured.value = false;
      measure();
    });
  },
);

watch(
  () => [
  props.speed,
  props.gap,
  props.delay,
    props.mode,
    props.tolerance,
    props.minDurationMs,
    props.maxDurationMs,
  ],
  () => scheduleMeasure(),
);

watch(
  () => props.pauseOffscreen,
  () => {
    intersectionObserver?.disconnect();
    intersectionObserver = null;
    offscreenPaused.value = false;
    setupIntersectionObserver();
  },
);

onMounted(() => {
  setupMotionQuery();
  setupFonts();
  setupResizeObserver();
  setupIntersectionObserver();
  // 首帧同步测量：避免先显示截断态再切滚动造成闪烁/跳动。
  void nextTick(() => measure());
});

onBeforeUnmount(() => {
  disposed = true;
  if (measureRaf) {
    cancelAnimationFrame(measureRaf);
    measureRaf = 0;
  }
  resizeObserver?.disconnect();
  resizeObserver = null;
  intersectionObserver?.disconnect();
  intersectionObserver = null;
  releaseFonts();
  fontsReadyPromise = null;
  if (motionQuery) {
    try {
      // 匿名监听在 close 时随 MediaQueryList 失效；这里仅清理引用，避免误移除其它监听。
      motionQuery = null;
    } catch {
      /* ignore */
    }
  }
});
</script>

<template>
  <component
    :is="tag"
    ref="rootEl"
    class="scrolling-text"
    :class="{ 'is-scrolling': scrolling, 'is-paused': paused, 'is-multiline': multiline }"
    :style="{ '--marquee-lines': `${props.lines}` }"
    :data-scrolling="scrolling ? 'true' : 'false'"
    :data-overflow="overflowing ? 'true' : 'false'"
    :data-marquee-mode="props.mode"
    :data-marquee-paused="paused ? 'true' : 'false'"
    :data-reduced-motion="reduced ? 'true' : 'false'"
    :data-respect-reduced="props.respectReducedMotion ? 'true' : 'false'"
    :data-marquee-ready="measured ? 'true' : 'false'"
    :data-animated="props.animated ? 'true' : 'false'"
    :data-lines="props.lines"
    :title="overflowing ? props.text : undefined"
    @pointerenter="onPointerEnter"
    @pointerleave="onPointerLeave"
    @pointerdown="onPointerDown"
    @pointerup="onPointerUp"
    @pointercancel="onPointerUp"
    @focusin="onFocusIn"
    @focusout="onFocusOut"
  >
    <span :key="runKey" class="marquee-track" data-marquee-track :style="trackStyle">
      <span ref="copyEl" class="marquee-copy" data-marquee-copy>{{ props.text }}</span>
<span
          v-if="scrolling && props.mode !== 'bounce'"
          class="marquee-copy marquee-clone"
        data-marquee-clone
        aria-hidden="true"
      >{{ props.text }}</span>
    </span>
  </component>
</template>

<style scoped>
.scrolling-text {
  display: block;
  max-width: 100%;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  /* 不设置 font-size/line-height/color：完整继承宿主样式，避免布局跳动 */
}

.marquee-track {
  display: inline-flex;
  align-items: baseline;
  gap: var(--marquee-gap, 24px);
  max-width: none;
  vertical-align: top;
  pointer-events: none;
  will-change: transform;
}

/* 静态态（短文本 / reduced-motion / 首次渲染）：单副本，可截断显示省略号 */
.scrolling-text[data-scrolling='false'] .marquee-track {
  display: block;
  max-width: 100%;
  overflow: hidden;
}

.scrolling-text[data-scrolling='false'] .marquee-copy {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  vertical-align: top;
}

/* 不动模式：课表文字改为两行换行显示，不再启动滚动动画 */
.scrolling-text.is-multiline {
  white-space: normal;
  text-overflow: clip;
}

.scrolling-text.is-multiline .marquee-track {
  display: block;
  max-width: 100%;
  white-space: normal;
}

.scrolling-text.is-multiline .marquee-copy {
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: var(--marquee-lines, 2);
  line-clamp: var(--marquee-lines, 2);
  white-space: normal;
  overflow: hidden;
  text-overflow: ellipsis;
  word-break: break-word;
  max-width: 100%;
  vertical-align: top;
}

/* 滚动态：副本不被截断，轨道宽度由内容撑开，靠根元素 overflow:hidden 裁剪 */
.scrolling-text[data-scrolling='true'] .marquee-copy {
  display: inline-block;
  flex: none;
  max-width: none;
  overflow: visible;
  text-overflow: clip;
  white-space: nowrap;
  vertical-align: top;
}

.marquee-clone {
  user-select: none;
  -webkit-user-select: none;
}

.scrolling-text[data-scrolling='true'] .marquee-track {
  animation-name: marquee-loop;
  animation-duration: var(--marquee-duration, 6000ms);
  animation-delay: var(--marquee-delay, 1200ms);
  animation-timing-function: linear;
  animation-iteration-count: infinite;
  animation-direction: normal;
  animation-fill-mode: both;
  animation-play-state: running;
}

.scrolling-text[data-scrolling='true'][data-marquee-mode='cycle'] .marquee-track {
  animation-name: marquee-cycle;
}

.scrolling-text[data-scrolling='true'][data-marquee-mode='bounce'] .marquee-track {
  animation-name: marquee-bounce;
  animation-timing-function: ease-in-out;
  animation-direction: alternate;
}

.scrolling-text[data-scrolling='true'] .marquee-track {
  transform: translateX(0);
}

.scrolling-text.is-paused .marquee-track {
  animation-play-state: paused;
}

/* 双重保险：即使 JS 尚未响应 reduce 偏好，CSS 也停止动画（respectReducedMotion=false 时保留动画） */
@media (prefers-reduced-motion: reduce) {
  .scrolling-text[data-respect-reduced='true'] .marquee-track {
    animation: none !important;
    transform: translateX(0) !important;
  }
}

@keyframes marquee-loop {
  from {
    transform: translateX(0);
  }
  to {
    transform: translateX(calc(-1 * var(--marquee-distance, 0px)));
  }
}

/*
 * cycle：开头 25% 时间停在起点（显示开头若干字），随后 75% 时间缓慢滚到
 * 第二份副本对齐起点（画面再次显示开头），循环回到 0% 后继续停住。
 * 固定 25/75 与 MARQUEE_CYCLE_PAUSE_SHARE=0.25 对应；duration 由 marquee.ts 计算为
 * scrollMs + pauseMs，其中 pauseMs = scrollMs / 3。
 */
@keyframes marquee-cycle {
  0%,
  25% {
    transform: translateX(0);
  }
  100% {
    transform: translateX(calc(-1 * var(--marquee-distance, 0px)));
  }
}

@keyframes marquee-bounce {
  from {
    transform: translateX(0);
  }
  to {
    transform: translateX(calc(-1 * var(--marquee-distance, 0px)));
  }
}
</style>
