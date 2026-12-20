<script setup lang="ts">
/**
 * 胶囊诊断页（1.4.2）。
 *
 * 汇总展示胶囊的权限、开关与服务状态，并提供：
 * - 测试系统胶囊 / 测试悬浮；
 * - 模拟课前 / 上课中 / 课间课表（注入原生后切到后台观察，恢复真实课表）。
 *
 * 所有打开系统设置与切换胶囊模式的入口统一收口到「设置」；本页不提供权限修复按钮与
 * 胶囊模式切换入口，也不自动跳转系统设置（测试缺权限时只提示「请在设置中授权」）。
 *
 * 约定：
 * - 所有原生封装都不 throw；本组件也不因诊断失败影响主流程；
 * - 「弹出成功 / 原生返回 shown=true」不等于保证真机一定显示，文案不写「测试通过」；
 * - 关闭组件时总是恢复真实课表（安全吞错）。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import {
  getCapsuleDiagnostics,
  hudOemLabel,
  syncHudSchedule,
  testHudCapsule,
} from './hud';
import type { CapsuleDiagnostics, HudCourse } from './hud';

const props = defineProps<{
  open: boolean;
  appVersion: string;
  /** 恢复当前真实课表（由 App 用真实今日课程重新 syncHudSchedule）；不会 throw 更好，抛错也会被吞掉 */
  restoreSchedule: () => Promise<void>;
}>();

const emit = defineEmits<{
  (e: 'update:open', value: boolean): void;
  (e: 'close'): void;
  (e: 'refresh-hud'): void;
}>();

type TestKind = 'system' | 'custom';
type SimKind = 'before' | 'inclass' | 'break';

const SIM_LABELS: Record<SimKind, string> = {
  before: '课前（10 分钟后开始）',
  inclass: '上课中',
  break: '课间（上一节已下课、下一节 20 分钟后开始）',
};

const TEST_TITLES: Record<TestKind, string> = {
  system: '测试系统胶囊结果',
  custom: '测试悬浮结果',
};

const diagnostics = ref<CapsuleDiagnostics | null>(null);
const loading = ref(false);
const loadError = ref('');
/** 正在执行的动作标识；非空时禁用会重复触发的按钮 */
const busyKind = ref('');
const lastTest = ref<{
  kind: TestKind;
  ok: boolean;
  text: string;
  path: string;
  mode: string;
} | null>(null);
const simulated = ref<SimKind | ''>('');
const simMessage = ref('');
const restoreMessage = ref('');
let reloadTimer: number | undefined;
let lateReloadTimer: number | undefined;

const busy = computed(() => !!busyKind.value);

const deviceLine = computed(() => {
  const d = diagnostics.value;
  if (!d) return '—';
  const parts = [d.manufacturer, d.brand, d.model]
    .map((part) => part.trim())
    .filter(Boolean)
    .filter((part, index, list) => index === 0 || part.toLowerCase() !== list[index - 1].toLowerCase());
  return parts.join(' ') || '未知设备';
});

const androidLine = computed(() => {
  const d = diagnostics.value;
  if (!d) return '—';
  const version = d.androidVersion || '未知版本';
  return d.sdkInt ? `${version}（API ${d.sdkInt}）` : version;
});

const oemText = computed(() => hudOemLabel(diagnostics.value?.oem || 'other'));
const oemLine = computed(() => `${oemText.value}（${diagnostics.value?.oem || 'other'}）`);

const capsuleStateText = computed(() => {
  const d = diagnostics.value;
  if (!d) return '—';
  if (d.islandMode === 'custom') {
    return d.islandVisible ? '悬浮胶囊显示中' : '悬浮胶囊当前未显示';
  }
  return d.liveUpdateActive ? '系统胶囊显示时段中' : '系统胶囊当前未显示';
});

/**
 * 「为什么没弹胶囊？」的自动解释：把权限、开关、最近一次到点的 path 与「后台 FGS 限制」串起来，
 * 让用户不用猜。注意：只能解释原生侧能观测到的事实，不能证明系统胶囊一定被 SystemUI 渲染。
 * 权限建议统一为「可在设置一键开启」，本页不提供也不自动打开系统设置。
 */
const whyHints = computed(() => {
  const d = diagnostics.value;
  if (!d) return [];
  const hints: string[] = [];
  if (!d.exactAlarmAllowed) {
    hints.push('精确闹钟未开启：课程胶囊/课前悬浮提醒可能延迟；可在设置一键开启。');
  }
  if (!d.overlayAllowed && (d.islandMode === 'custom' || !d.promotedAllowed)) {
    hints.push('悬浮窗未开启：自定义悬浮胶囊与课前悬浮提醒无法显示；可在设置一键开启。');
  }
  if (d.oem === 'oneplus') {
    hints.push('一加用户：请到系统设置 → 通知与状态栏 → 流体云（实时活动），为 ClassUp 打开权限。');
  }
  if (!hints.length) {
    hints.push('权限与开关正常；若系统胶囊仍未显示，请检查厂商的流体云/实时活动设置与勿扰模式。');
  }
  return hints;
});

function pad2(n: number): string {
  return String(n).padStart(2, '0');
}

function localDateString(date: Date): string {
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())}`;
}

function clampMinutes(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, Math.round(value)));
}

function makeMockCourse(name: string, startMinutes: number, endMinutes: number): HudCourse {
  const start = clampMinutes(startMinutes, 0, 1439);
  const end = Math.max(start + 1, clampMinutes(endMinutes, 0, 1440));
  return { name, room: '模拟教室', startMinutes: start, endMinutes: end };
}

/**
 * 构造模拟今日课程（分钟均为当天 00:00 起）：
 * - 课前：10 分钟后开始（leadMinutes=30，进入课前提前量窗口）；
 * - 上课中：30 分钟前开始、65 分钟后结束；
 * - 课间：上一节 45 分钟前结束（落在 10–80 分钟区间），下一节 20 分钟后开始（落在 30 分钟提前量内）。
 */
function buildMockCourses(kind: SimKind, now: Date): HudCourse[] {
  const nowMin = now.getHours() * 60 + now.getMinutes();
  if (kind === 'before') {
    const start = Math.min(nowMin + 10, 1439);
    return [makeMockCourse('模拟课程（10 分钟后开始）', start, start + 95)];
  }
  if (kind === 'inclass') {
    const start = Math.max(0, nowMin - 30);
    return [makeMockCourse('模拟课程（上课中）', start, nowMin + 65)];
  }
  const courses: HudCourse[] = [];
  const prevEnd = nowMin - 45;
  if (prevEnd > 0) {
    courses.push(makeMockCourse('模拟上一节（已下课）', prevEnd - 95, prevEnd));
  }
  const nextStart = Math.min(nowMin + 20, 1439);
  courses.push(makeMockCourse('模拟下一节（20 分钟后）', nextStart, nextStart + 95));
  return courses;
}

function clearReloadTimers() {
  if (reloadTimer) {
    window.clearTimeout(reloadTimer);
    reloadTimer = undefined;
  }
  if (lateReloadTimer) {
    window.clearTimeout(lateReloadTimer);
    lateReloadTimer = undefined;
  }
}

/** 延迟重新拉取诊断：用于等原生异步更新状态（注入/测试/切换模式后） */
function scheduleReload(delay = 900, late = 0) {
  clearReloadTimers();
  reloadTimer = window.setTimeout(() => {
    reloadTimer = undefined;
    if (props.open) void loadDiagnostics();
  }, delay);
  if (late > 0) {
    lateReloadTimer = window.setTimeout(() => {
      lateReloadTimer = undefined;
      if (props.open) void loadDiagnostics();
    }, late);
  }
}

async function loadDiagnostics(showLoading = false) {
  if (showLoading) loading.value = true;
  try {
    diagnostics.value = await getCapsuleDiagnostics();
    loadError.value = '';
  } catch {
    loadError.value = '读取诊断信息失败，请稍后重试';
  } finally {
    if (showLoading) loading.value = false;
  }
}

function onForegroundWhileOpen() {
  if (!props.open || document.visibilityState !== 'visible') return;
  void loadDiagnostics();
  scheduleReload(700);
}

function onKeydown(event: KeyboardEvent) {
  if (!props.open || event.key !== 'Escape') return;
  event.preventDefault();
  void close();
}

async function restoreRealSchedule(showFeedback = false): Promise<boolean> {
  try {
    await props.restoreSchedule();
    simulated.value = '';
    if (showFeedback) {
      simMessage.value = '';
      restoreMessage.value = '已恢复真实课表';
    }
    return true;
  } catch {
    if (showFeedback) restoreMessage.value = '恢复真实课表失败，请重新打开 App 后再试';
    return false;
  }
}

async function close() {
  if (busyKind.value === 'close') return;
  busyKind.value = 'close';
  clearReloadTimers();
  // 无论是否注入过模拟课表，关闭前都恢复真实课表（安全吞错）
  await restoreRealSchedule(false);
  busyKind.value = '';
  emit('update:open', false);
  emit('close');
  emit('refresh-hud');
}

async function onRestoreSchedule() {
  if (busy.value) return;
  busyKind.value = 'restore';
  simMessage.value = '';
  restoreMessage.value = '';
  try {
    await restoreRealSchedule(true);
    await loadDiagnostics();
    emit('refresh-hud');
    scheduleReload(900);
  } finally {
    busyKind.value = '';
  }
}

async function simulate(kind: SimKind) {
  if (busy.value) return;
  busyKind.value = `sim-${kind}`;
  restoreMessage.value = '';
  lastTest.value = null;
  try {
    const now = new Date();
    const courses = buildMockCourses(kind, now);
    await syncHudSchedule({ date: localDateString(now), courses, leadMinutes: 30 });
    simulated.value = kind;
    simMessage.value = `已注入模拟课表（${SIM_LABELS[kind]}），请切到后台观察约 15–30 秒后返回；观察完请点「恢复真实课表」。`;
    await loadDiagnostics();
    emit('refresh-hud');
    scheduleReload(900, 2600);
  } catch {
    simMessage.value = '注入模拟课表失败，请稍后重试。';
  } finally {
    busyKind.value = '';
  }
}

function systemTestText(result: {
  shown: boolean;
  mode: 'system' | 'custom';
  needsOverlayPermission: boolean;
  reason?: string;
  promotedAllowed: boolean;
  liveUpdateSupported: boolean;
  notificationsEnabled: boolean;
}): string {
  if (result.shown) {
    return result.mode === 'custom' || result.promotedAllowed ? '弹出成功' : '已发送，请允许实时更新';
  }
  const reasons: string[] = [];
  if (result.reason === 'notifications_disabled' || !result.notificationsEnabled) {
    reasons.push('通知权限未开启');
  }
  if (result.reason === 'unsupported' || !result.liveUpdateSupported) {
    reasons.push('当前系统不支持系统胶囊');
  }
  if (
    result.reason === 'promoted_not_allowed' ||
    result.reason === 'not_promoted' ||
    !result.promotedAllowed
  ) {
    reasons.push('未允许实时更新');
  }
  if (result.needsOverlayPermission || result.reason === 'no_overlay_permission') {
    reasons.push('缺少悬浮窗权限');
  }
  if (!reasons.length) reasons.push(result.reason ? `原因：${result.reason}` : '原生未发出');
  return `未弹出：${reasons.join('；')}`;
}

async function runSystemCapsuleTest() {
  if (busy.value) return;
  busyKind.value = 'test-system';
  try {
    const result = await testHudCapsule('system');
    const ok = !!result.shown;
    lastTest.value = {
      kind: 'system',
      ok,
      text: systemTestText(result),
      path: result.mode === 'custom' ? 'card' : 'system',
      mode: result.mode,
    };
    await loadDiagnostics();
    emit('refresh-hud');
    scheduleReload(900);
  } catch {
    lastTest.value = {
      kind: 'system',
      ok: false,
      text: '测试系统胶囊失败，请稍后重试',
      path: 'system',
      mode: 'system',
    };
  } finally {
    busyKind.value = '';
  }
}

async function runCustomCapsuleTest() {
  if (busy.value) return;
  busyKind.value = 'test-custom';
  try {
    // 权限统一在「设置 → 权限设置」授权：本页不自动打开系统设置，只提示
    if (!diagnostics.value?.overlayAllowed) {
      lastTest.value = {
        kind: 'custom',
        ok: false,
        text: '请先在设置中授权悬浮窗，再测试',
        path: 'card',
        mode: 'custom',
      };
      return;
    }
    const result = await testHudCapsule('custom');
	const ok = !!result.shown;
	let text: string;
	if (ok) {
		text = '弹出成功';
    } else if (result.needsOverlayPermission || result.reason === 'no_overlay_permission') {
      text = '请先在设置中授权悬浮窗，再测试';
    } else if (result.reason === 'unsupported') {
      text = '当前设备不支持自定义悬浮';
    } else if (result.reason === 'notifications_disabled' || !result.notificationsEnabled) {
      text = '通知权限未开启';
    } else {
      text = `未弹出${result.reason ? `（${result.reason}）` : ''}`;
    }
    lastTest.value = {
      kind: 'custom',
      ok,
      text,
      path: result.mode === 'system' ? 'system' : 'card',
      mode: result.mode,
    };
    await loadDiagnostics();
    emit('refresh-hud');
    scheduleReload(900);
  } catch {
    lastTest.value = {
      kind: 'custom',
      ok: false,
      text: '测试悬浮失败，请稍后重试',
      path: 'card',
      mode: 'custom',
    };
  } finally {
    busyKind.value = '';
  }
}

function onRefreshClick() {
  if (busy.value || loading.value) return;
  void loadDiagnostics();
  void refreshHudNow();
}

async function refreshHudNow() {
  emit('refresh-hud');
}

watch(
  () => props.open,
  (open) => {
    if (!open) return;
    lastTest.value = null;
    simMessage.value = '';
    restoreMessage.value = '';
    simulated.value = '';
    loadError.value = '';
    void loadDiagnostics(true);
    emit('refresh-hud');
  },
  { immediate: true },
);

onMounted(() => {
  document.addEventListener('visibilitychange', onForegroundWhileOpen);
  window.addEventListener('focus', onForegroundWhileOpen);
  document.addEventListener('keydown', onKeydown);
});

onBeforeUnmount(() => {
  clearReloadTimers();
  document.removeEventListener('visibilitychange', onForegroundWhileOpen);
  window.removeEventListener('focus', onForegroundWhileOpen);
  document.removeEventListener('keydown', onKeydown);
});
</script>

<template>
  <Teleport to="body">
    <Transition name="cd-fade">
      <div
        v-if="open"
        class="capsule-diagnostics-overlay"
        role="dialog"
        aria-modal="true"
        aria-label="胶囊诊断"
        data-testid="capsule-diagnostics"
        @click.self="close"
      >
        <div class="capsule-diagnostics-card">
          <header class="cd-head">
            <div class="cd-head-copy">
              <h2>胶囊诊断</h2>
              <p class="cd-sub">ClassUp v{{ appVersion }} · 查看状态、投递路径与最近到点记录</p>
            </div>
            <div class="cd-head-actions">
              <button
                type="button"
                class="cd-btn"
                data-testid="cd-refresh"
                :disabled="busy || loading"
                @click="onRefreshClick"
              >
                {{ loading ? '刷新中…' : '刷新' }}
              </button>
              <button
                type="button"
                class="cd-btn cd-close"
                data-testid="cd-close"
                :disabled="busyKind === 'close'"
                @click="close"
              >
                关闭
              </button>
            </div>
          </header>

          <div class="cd-body">
            <p v-if="loading && !diagnostics" class="cd-hint">正在读取诊断信息…</p>
            <p v-else-if="loadError" class="cd-error">{{ loadError }}</p>

            <template v-else-if="diagnostics">
	<!-- 为什么没显示：权限/开关自动解释 -->
	<div class="cd-alert cd-why" role="note" data-testid="cd-why-hints">
		<strong>为什么没显示？</strong>
                <ul class="cd-why-list">
                  <li v-for="(hint, idx) in whyHints" :key="idx">{{ hint }}</li>
                </ul>
	<p class="cd-hint">
		「已显示 / shown=true」只表示原生已提交通知/胶囊请求。
	</p>
              </div>

              <!-- 设备与系统 -->
              <section class="cd-section">
                <h3>设备与系统</h3>
                <div class="cd-grid">
                  <div class="cd-status-row">
                    <span class="cd-label">设备</span>
                    <span class="cd-value">{{ deviceLine }}</span>
                  </div>
                  <div class="cd-status-row">
                    <span class="cd-label">Android</span>
                    <span class="cd-value">{{ androidLine }}</span>
                  </div>
                  <div class="cd-status-row">
                    <span class="cd-label">OEM</span>
                    <span class="cd-value">{{ oemLine }}</span>
                  </div>
                </div>
              </section>

              <!-- 权限与开关 -->
              <section class="cd-section">
                <h3>权限与开关</h3>
                <div class="cd-grid">
                  <div class="cd-status-row">
                    <span class="cd-label">通知权限</span>
                    <span class="cd-state" :class="diagnostics.notificationsEnabled ? 'ok' : 'bad'">
                      {{ diagnostics.notificationsEnabled ? '已开启' : '未开启' }}
                    </span>
                  </div>
                  <div class="cd-status-row">
                    <span class="cd-label">系统实时更新</span>
                    <span class="cd-state" :class="diagnostics.promotedAllowed ? 'ok' : 'bad'">
                      {{ diagnostics.promotedAllowed ? '已允许' : '未允许（可能只显示普通通知）' }}
                    </span>
                  </div>
                  <div class="cd-status-row">
                    <span class="cd-label">系统胶囊支持</span>
                    <span class="cd-state" :class="diagnostics.liveUpdateSupported ? 'ok' : 'bad'">
                      {{ diagnostics.liveUpdateSupported ? '支持' : '不支持（需 Android 16+ 或厂商适配）' }}
                    </span>
                  </div>
                  <div class="cd-status-row">
                    <span class="cd-label">悬浮窗权限</span>
                    <span class="cd-state" :class="diagnostics.overlayAllowed ? 'ok' : 'bad'">
                      {{ diagnostics.overlayAllowed ? '已授权' : '未授权' }}
                    </span>
                  </div>
                  <div class="cd-status-row">
                    <span class="cd-label">精确闹钟</span>
                    <span class="cd-state" :class="diagnostics.exactAlarmAllowed ? 'ok' : 'bad'">
                      {{ diagnostics.exactAlarmAllowed ? '已允许' : '未允许（提醒可能延迟）' }}
                    </span>
                  </div>
                  <div class="cd-status-row">
				<span class="cd-label">耗电行为控制</span>
				<span class="cd-state" :class="diagnostics.batteryOptimizationIgnored ? 'ok' : 'bad'">
					{{ diagnostics.batteryOptimizationIgnored ? '已允许后台运行' : '未允许（可能延迟）' }}
				</span>
                  </div>
                  <div class="cd-status-row">
                    <span class="cd-label">实时胶囊开关</span>
                    <span class="cd-value">
                      {{ diagnostics.islandEnabled ? '已开启' : '已关闭' }} · 模式：{{
                        diagnostics.islandMode === 'custom' ? '自定义悬浮' : '系统胶囊'
                      }}
                    </span>
                  </div>
                  <div class="cd-status-row">
                    <span class="cd-label">服务 / 胶囊</span>
                    <span class="cd-value">
                      服务{{ diagnostics.serviceRunning ? '运行中' : '未运行' }} ·
                      {{ capsuleStateText }}
                    </span>
                  </div>
                </div>
              </section>

              <!-- 测试 -->
              <section class="cd-section">
                <h3>测试投递</h3>
                <div class="cd-actions">
                  <button
                    type="button"
                    class="cd-btn"
                    data-testid="cd-test-system"
                    :disabled="busy"
                    @click="runSystemCapsuleTest"
                  >
                    {{ busyKind === 'test-system' ? '测试中…' : '测试系统胶囊' }}
                  </button>
                  <button
                    type="button"
                    class="cd-btn"
                    data-testid="cd-test-custom"
                    :disabled="busy"
                    @click="runCustomCapsuleTest"
                  >
                    {{ busyKind === 'test-custom' ? '测试中…' : '测试悬浮' }}
                  </button>
                </div>
                <div
                  v-if="lastTest"
                  class="cd-last-result"
                  :class="lastTest.ok ? 'ok' : 'bad'"
                  data-testid="cd-last-result"
                >
                  <strong>{{ TEST_TITLES[lastTest.kind] }}</strong>
                  <span>{{ lastTest.text }}</span>
                </div>
                <p class="cd-hint">
                  测试会立即走一遍真实投递路径：系统胶囊约 15 秒、悬浮胶囊约 12 秒。
                  「弹出成功」只表示原生已发出请求/通知，最终是否显示由系统与厂商决定。
                </p>
              </section>

              <!-- 模拟课表 -->
              <section class="cd-section">
                <h3>模拟课表（观察胶囊/悬浮卡片）</h3>
                <div class="cd-actions">
                  <button
                    type="button"
                    class="cd-btn"
                    data-testid="cd-sim-before"
                    :disabled="busy"
                    @click="simulate('before')"
                  >
                    {{ busyKind === 'sim-before' ? '注入中…' : '模拟课前（10 分钟后）' }}
                  </button>
                  <button
                    type="button"
                    class="cd-btn"
                    data-testid="cd-sim-inclass"
                    :disabled="busy"
                    @click="simulate('inclass')"
                  >
                    {{ busyKind === 'sim-inclass' ? '注入中…' : '模拟上课中' }}
                  </button>
                  <button
                    type="button"
                    class="cd-btn"
                    data-testid="cd-sim-break"
                    :disabled="busy"
                    @click="simulate('break')"
                  >
                    {{ busyKind === 'sim-break' ? '注入中…' : '模拟课间' }}
                  </button>
                  <button
                    type="button"
                    class="cd-btn"
                    data-testid="cd-restore-schedule"
                    :disabled="busy"
                    @click="onRestoreSchedule"
                  >
                    {{ busyKind === 'restore' ? '恢复中…' : '恢复真实课表' }}
                  </button>
                </div>
                <p v-if="simMessage" class="cd-notice" data-testid="cd-sim-message">{{ simMessage }}</p>
                <p v-if="simulated" class="cd-hint" data-testid="cd-sim-active">
                  当前正在使用模拟课表：{{ SIM_LABELS[simulated] }}。请切到后台观察 15–30 秒；
                  返回本页会自动刷新状态，也可点「刷新」。
                </p>
                <p v-if="restoreMessage" class="cd-notice" data-testid="cd-restore-message">{{ restoreMessage }}</p>
                <p class="cd-hint">
                  模拟会用临时课表覆盖原生今日课表（leadMinutes=30），仅用于观察胶囊/悬浮卡片是否出现；
                  关闭本页或点「恢复真实课表」会恢复当前真实课表。
                </p>
              </section>

            </template>
          </div>

          <footer class="cd-foot">
            <span class="cd-hint">所有检测仅在本机进行，不上传任何数据；权限与系统设置在「设置」中一键开启。</span>
            <button type="button" class="cd-btn" :disabled="busyKind === 'close'" @click="close">关闭</button>
          </footer>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.capsule-diagnostics-overlay {
  position: fixed;
  inset: 0;
  /* 高于设置弹窗(10)、学习页(40)、诊断面板(55)、HudPrompt(58)、Guide(60)，低于开屏(80)与 toast(100) */
  z-index: 65;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: max(14px, env(safe-area-inset-top)) max(14px, env(safe-area-inset-right))
    max(14px, env(safe-area-inset-bottom)) max(14px, env(safe-area-inset-left));
  background: rgba(16, 22, 36, 0.58);
  animation: cd-overlay-in 160ms ease-out;
}

.capsule-diagnostics-card {
  display: flex;
  flex-direction: column;
  width: 100%;
  max-width: 520px;
  max-height: 92vh;
  overflow: hidden;
  border-radius: 20px;
  background: var(--surface, #ffffff);
  color: var(--text, #1f2430);
  box-shadow: 0 24px 60px rgba(10, 16, 30, 0.36);
  animation: cd-card-in 220ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.cd-head {
  flex: none;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  padding: 16px 16px 12px;
  border-bottom: 1px solid var(--line, #e9ebf0);
}

.cd-head-copy {
  min-width: 0;
}

.cd-head h2 {
  margin: 0;
  font-size: 18px;
  font-weight: 700;
  line-height: 1.35;
}

.cd-sub {
  margin: 3px 0 0;
  font-size: 11px;
  line-height: 1.5;
  color: var(--muted, #6b7280);
}

.cd-head-actions {
  flex: none;
  display: flex;
  align-items: center;
  gap: 6px;
}

.cd-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
  overscroll-behavior: contain;
  padding: 12px 16px 6px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.cd-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.cd-section h3 {
  margin: 0;
  font-size: 13px;
  font-weight: 700;
  color: var(--text, #1f2430);
}

.cd-grid {
  display: flex;
  flex-direction: column;
  gap: 0;
  border: 1px solid var(--line, #e9ebf0);
  border-radius: 12px;
  padding: 2px 10px;
  background: #fafbfc;
}

.cd-status-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 7px 0;
  border-bottom: 1px dashed var(--line, #e9ebf0);
  font-size: 12px;
  line-height: 1.45;
}

.cd-status-row:last-child {
  border-bottom: 0;
}

.cd-label {
  flex: none;
  color: var(--muted, #6b7280);
}

.cd-value {
  min-width: 0;
  text-align: right;
  color: var(--text, #1f2430);
  word-break: break-word;
}

.cd-state {
  flex: none;
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  line-height: 1.5;
  white-space: nowrap;
}

.cd-state.ok {
  background: #e8f6ee;
  color: #1f7a4a;
}

.cd-state.bad {
  background: #fdecec;
  color: #b33a3a;
}

.cd-alert {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 11px 12px;
  border-radius: 12px;
  border: 1px solid #f3d9a4;
  background: #fff8e8;
  color: #6b4a13;
}

.cd-alert strong {
  font-size: 13px;
}

.cd-alert p {
  margin: 0;
  font-size: 12px;
  line-height: 1.6;
}

.cd-why-list {
  margin: 0;
  padding-left: 18px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  line-height: 1.55;
}

.cd-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.cd-btn {
  font: inherit;
  font-size: 12.5px;
  line-height: 1.2;
  padding: 8px 12px;
  border-radius: 999px;
  border: 1px solid var(--line, #e2e5ec);
  background: #fff;
  color: var(--text, #1f2430);
  cursor: pointer;
  white-space: nowrap;
}

.cd-btn:hover:not(:disabled) {
  border-color: var(--brand, #4f8cff);
}

.cd-btn:disabled {
  opacity: 0.55;
  cursor: default;
}

.cd-btn.cd-close {
  border-color: transparent;
  background: var(--brand, #4f8cff);
  color: #fff;
  font-weight: 600;
}

.cd-hint {
  margin: 0;
  font-size: 11px;
  line-height: 1.55;
  color: var(--muted, #6b7280);
}

.cd-notice {
  margin: 0;
  font-size: 12px;
  line-height: 1.55;
  color: #2f7d4f;
}

.cd-error {
  margin: 0;
  font-size: 12px;
  line-height: 1.55;
  color: #d64545;
}

.cd-fire-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.cd-fire-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 9px 10px;
  border: 1px solid var(--line, #e9ebf0);
  border-radius: 10px;
  background: #fafbfc;
  font-size: 11.5px;
  line-height: 1.5;
  color: var(--muted, #6b7280);
}

.cd-fire-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.cd-fire-title {
  font-size: 12.5px;
  color: var(--text, #1f2430);
  word-break: break-word;
}

.cd-fire-test {
  display: inline-flex;
  align-items: center;
  padding: 1px 6px;
  border-radius: 999px;
  background: #eaf2ff;
  color: #2f62c4;
  font-size: 10.5px;
  font-weight: 600;
}

.cd-fire-shown {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 10.5px;
  font-weight: 600;
}

.cd-fire-shown.ok {
  background: #e8f6ee;
  color: #1f7a4a;
}

.cd-fire-shown.bad {
  background: #fdecec;
  color: #b33a3a;
}

.cd-fire-meta,
.cd-fire-times,
.cd-fire-flags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
}

.cd-fire-flags {
  color: #8a92a3;
  font-size: 10.5px;
}

.cd-last-result {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 9px 10px;
  border-radius: 10px;
  font-size: 12px;
  line-height: 1.55;
}

.cd-last-result.ok {
  border: 1px solid #bfe6cf;
  background: #f0faf4;
  color: #1f6b43;
}

.cd-last-result.bad {
  border: 1px solid #f3c9c9;
  background: #fdf3f3;
  color: #a83b3b;
}

.cd-last-result strong {
  font-size: 12px;
}

.cd-foot {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 16px calc(12px + env(safe-area-inset-bottom, 0px));
  border-top: 1px solid var(--line, #e9ebf0);
}

@keyframes cd-overlay-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

@keyframes cd-card-in {
  from {
    opacity: 0;
    transform: translateY(14px) scale(0.98);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

.cd-fade-enter-active,
.cd-fade-leave-active {
  transition: opacity 160ms ease;
}

.cd-fade-enter-from,
.cd-fade-leave-to {
  opacity: 0;
}

@media (max-width: 480px) {
  .capsule-diagnostics-overlay {
    padding: max(8px, env(safe-area-inset-top)) 8px max(8px, env(safe-area-inset-bottom));
  }

  .capsule-diagnostics-card {
    max-height: 94vh;
    border-radius: 16px;
  }

  .cd-head,
  .cd-body {
    padding-left: 12px;
    padding-right: 12px;
  }

  .cd-foot {
    padding-left: 12px;
    padding-right: 12px;
  }

  .cd-status-row {
    align-items: flex-start;
  }

  .cd-state {
    white-space: normal;
    text-align: right;
  }
}

@media (prefers-reduced-motion: reduce) {
  .capsule-diagnostics-overlay,
  .capsule-diagnostics-card {
    animation-duration: 0.01ms !important;
  }
}
</style>
