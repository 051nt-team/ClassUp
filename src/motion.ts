/**
 * 「动效」的共享定义与零依赖工具。
 *
 * 约束：
 * - 所有动效都可由 settings.effects 独立关闭；关闭后不保留事件/样式。
 * - FLIP、轻震动都要先检查 prefers-reduced-motion。
 * - 不使用第三方动画库，避免增加 WebView 负担。
 */

export type EffectKey =
  | 'drag'
  | 'today'
  | 'todayDone'
  | 'press'
  | 'nowLine'
  | 'emptyStates'
  | 'courseText'
  | 'success'
  | 'haptics';

export interface EffectSettings {
  drag: boolean;
  today: boolean;
  todayDone: boolean;
  press: boolean;
  nowLine: boolean;
  emptyStates: boolean;
  courseText: boolean;
  success: boolean;
  haptics: boolean;
}

export interface EffectOption {
  key: EffectKey;
  label: string;
  hint: string;
}

/** 顺序即设置面板显示顺序。 */
export const EFFECT_KEYS: EffectKey[] = [
  'drag',
  'today',
  'todayDone',
  'press',
  'nowLine',
  'emptyStates',
  'courseText',
  'success',
  'haptics',
];

export const DEFAULT_EFFECTS: EffectSettings = {
  drag: true,
  today: true,
  todayDone: true,
  press: true,
  nowLine: true,
  emptyStates: true,
  courseText: false,
  success: true,
  haptics: true,
};

export const EFFECT_OPTIONS: EffectOption[] = [
  { key: 'drag', label: '拖课落位', hint: '长按课程拿起，磁吸目标节次，松手落位' },
  { key: 'today', label: '今日面板', hint: '进度条、当前课程和已上节数的柔和变化' },
  { key: 'todayDone', label: '今日结束态', hint: '当天结束后显示休息提示；无课显示空闲提示（会改变原隐藏行为）' },
  { key: 'press', label: '按压手感', hint: '课程卡按下轻微缩小并加阴影，关闭课程卡水波纹' },
  { key: 'nowLine', label: '当前时间线', hint: '周/日课表显示当前时间线与今日表头高亮' },
  { key: 'emptyStates', label: '空态与加载', hint: '空课表插画、空周提示气泡、学习页 3 行骨架' },
  { key: 'courseText', label: '课表文字滚动', hint: '默认关闭：课表文字静止，课名最多显示两行；开启后溢出时缓慢滚动' },
  { key: 'success', label: '成功反馈', hint: '成功提示带勾选图标和描边动画' },
  { key: 'haptics', label: '触感震动', hint: '拖课、切周/切页、成功时短震动' },
];

/** 从旧/损坏的本地设置中恢复：未知键忽略，缺失键使用默认值。 */
export function normalizeEffects(raw: unknown): EffectSettings {
  const result: EffectSettings = { ...DEFAULT_EFFECTS };
  if (typeof raw !== 'object' || raw === null) return result;
  const source = raw as Record<string, unknown>;
  for (const key of EFFECT_KEYS) {
    if (typeof source[key] === 'boolean') {
      result[key] = source[key] as boolean;
    }
  }
  return result;
}

export function prefersReducedMotion(): boolean {
  return (
    typeof window !== 'undefined' &&
    typeof window.matchMedia === 'function' &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  );
}

const SUCCESS_RE = /已复制|已保存|已导入|已切换|已移动|已删除|已生成|已发送|成功|完成/;
const FAILURE_RE = /失败|错误|无法|未移动|未保存/;

/** 只有成功语义且不含失败词时才做成功反馈。 */
export function isSuccessMessage(message: string): boolean {
  return SUCCESS_RE.test(message) && !FAILURE_RE.test(message);
}

let lastHapticAt = -Infinity;

/**
 * 轻震动；80ms 内只保留第一次，设备/权限不支持时静默忽略。
 * haptics 开关由调用方传入。
 */
export function triggerHaptic(enabled: boolean, pattern: number | number[] = 10): boolean {
  if (!enabled || prefersReducedMotion()) return false;
  if (typeof navigator === 'undefined' || typeof navigator.vibrate !== 'function') return false;
  const now = performance.now();
  if (now - lastHapticAt < 80) return false;
  lastHapticAt = now;
  try {
    return navigator.vibrate(pattern);
  } catch {
    return false;
  }
}

export interface FlipTarget {
  left: number;
  top: number;
  width: number;
  height: number;
}

/**
 * 把拖动浮层克隆到 body 做 FLIP 飞行；只操作临时节点，调用方随后可卸载原浮层。
 */
export function animateFlipClone(
  source: HTMLElement,
  target: FlipTarget,
  duration = 280,
): void {
  if (typeof document === 'undefined' || prefersReducedMotion()) return;
  const rect = source.getBoundingClientRect();
  if (!rect.width || !rect.height) return;
  const clone = source.cloneNode(true) as HTMLElement;
  clone.classList.remove('drag-conflict');
  clone.classList.add('course-flip-ghost');
  clone.setAttribute('aria-hidden', 'true');
  clone.style.position = 'fixed';
  clone.style.zIndex = '81';
  clone.style.left = `${rect.left}px`;
  clone.style.top = `${rect.top}px`;
  clone.style.width = `${rect.width}px`;
  clone.style.height = `${rect.height}px`;
  clone.style.margin = '0';
  clone.style.transform = 'none';
  clone.style.transition = 'none';
  clone.style.pointerEvents = 'none';
  document.body.appendChild(clone);

  const dx = target.left + target.width / 2 - (rect.left + rect.width / 2);
  const dy = target.top + target.height / 2 - (rect.top + rect.height / 2);
  const sx = Math.max(0.15, target.width / rect.width);
  const sy = Math.max(0.15, target.height / rect.height);
  const finish = () => clone.remove();
  if (typeof clone.animate === 'function') {
    const animation = clone.animate(
      [
        { transform: 'translate(0, 0) scale(1)', opacity: 0.97 },
        {
          transform: `translate(${dx}px, ${dy}px) scale(${sx}, ${sy})`,
          opacity: 0.3,
        },
      ],
      { duration, easing: 'cubic-bezier(0.22, 0.61, 0.36, 1)', fill: 'forwards' },
    );
    animation.finished.then(finish, finish);
  } else {
    window.setTimeout(finish, duration);
  }
}
