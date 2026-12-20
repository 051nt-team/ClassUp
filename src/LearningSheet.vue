<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import {
  clearLearningCache,
  describeTaskSchedule,
  filterTasks,
  formatDateTime,
  getLearningPlatform,
  getTaskCounts,
  getTaskStatusLabel,
  getTaskTone,
  isPendingTask,
  loadLearningCache,
  parseLearningError,
  saveLearningCache,
  sortTasks,
} from './learning';
import type {
  LearningPlatformAdapter,
  LearningPlatformId,
  LearningSnapshot,
  LearningSortOrder,
  LearningTask,
  LearningTaskFilter,
  LearningTaskType,
} from './learning';
import { logDiagnostics } from './diagnostics';

/**
 * 学习中心弹层（当前只接学习通，只读）。
 *
 * 用法（App.vue 由 lead 集成；本组件不修改 App.vue）：
 *   <LearningSheet v-model:open="showLearning" />
 * 或
 *   <LearningSheet :open="showLearning" @update:open="showLearning = $event" @close="showLearning = false" />
 *
 * Props：
 *   open      是否显示（必填）
 *   platform  平台 id，默认 'chaoxing'
 *   adapter   可选：注入自定义 LearningPlatformAdapter（多平台/预览/测试用；不传则用学习通适配器）
 * Emits：
 *   update:open(value)  请求父组件同步开关状态（v-model:open）
 *   close               请求关闭（同时会 emit update:open(false)）
 *
 * 组件内部自行完成：缓存读取/写入、登录态检查、登录/退出、同步、筛选/排序、错误/空态、只读声明；
 * 父组件只需维护 open 并放置入口按钮。交互只读：不答题、不提交、不刷课。
 */
const props = withDefaults(
  defineProps<{
    open: boolean;
    platform?: LearningPlatformId;
    adapter?: LearningPlatformAdapter;
    /** 嵌入模式：作为底部「学习」页签的整页内容，不显示弹层遮罩/关闭按钮，不锁 body 滚动 */
    embedded?: boolean;
    /** 开启「空态与加载」动效时，同步中用 3 行骨架代替旋转图标 */
    skeleton?: boolean;
  }>(),
  { platform: 'chaoxing' },
);

const emit = defineEmits<{
  (e: 'update:open', value: boolean): void;
  (e: 'close'): void;
  /** 请求打开「诊断与反馈」；note 为自动带入的上下文说明 */
  (e: 'feedback', note: string): void;
}>();

const platformId = computed<LearningPlatformId>(() => props.adapter?.id ?? props.platform);
const activeAdapter = computed<LearningPlatformAdapter>(() => props.adapter ?? getLearningPlatform(platformId.value));
const adapterName = computed(() => activeAdapter.value.name || '学习通');

const supported = ref(true);
const statusLoading = ref(false);
const loggedIn = ref(false);
const savedAt = ref<number | null>(null);
const syncing = ref(false);
const loggingIn = ref(false);
const loggingOut = ref(false);
const openingId = ref('');
const error = ref('');
const notice = ref('');
const snapshot = ref<LearningSnapshot | null>(null);
const fromCache = ref(false);
const activeTab = ref<LearningTaskType>('homework');
const filter = ref<LearningTaskFilter>('pending');
const sortOrder = ref<LearningSortOrder>('asc');
const confirmingLogout = ref(false);
const warningsExpanded = ref(false);
const nowTick = ref(Date.now());

const tabs: Array<{ type: LearningTaskType; label: string }> = [
  { type: 'homework', label: '作业' },
];

let autoSyncTried = false;
let tickTimer: number | null = null;
let keyHandler: ((event: KeyboardEvent) => void) | null = null;
let bodyLocked = false;
let previousBodyOverflow = '';

// ------------------------------------------------------------------ 派生状态

const tasks = computed<LearningTask[]>(() =>
  (snapshot.value?.tasks ?? []).filter((task) => task.type === 'homework'),
);
const counts = computed(() => getTaskCounts(tasks.value, nowTick.value));
const visibleTasks = computed<LearningTask[]>(() =>
  sortTasks(filterTasks(tasks.value, activeTab.value, filter.value, nowTick.value), sortOrder.value),
);
const warnings = computed<string[]>(() =>
  (snapshot.value?.warnings ?? []).filter((warning) => !warning.includes('考试')),
);
const visibleWarnings = computed<string[]>(() =>
  warningsExpanded.value ? warnings.value : warnings.value.slice(0, 2),
);
const hasWarningsMore = computed(() => warnings.value.length > 2);
const hasData = computed(() => tasks.value.length > 0);
const hasSynced = computed(() => !!snapshot.value?.syncedAt);
const tabName = computed(() => '作业');
const activeTotal = computed(() => counts.value[activeTab.value].total);
const lastSyncText = computed(() => {
  const text = formatDateTime(snapshot.value?.syncedAt, true);
  return text ? `上次同步：${text}` : '尚未同步';
});
const savedAtText = computed(() => (savedAt.value ? formatDateTime(savedAt.value, true) : ''));
const courseSummary = computed(() => {
  const n = snapshot.value?.courses.length ?? 0;
  return n > 0 ? `已同步 ${n} 门课程` : '';
});

const accountTitle = computed(() => {
  if (!supported.value) return '当前环境不支持';
  if (statusLoading.value && !loggedIn.value && !snapshot.value) return '正在检查登录状态…';
  if (loggedIn.value) return `已登录${adapterName.value}`;
  return `未登录${adapterName.value}`;
});

const accountSub = computed(() => {
  if (!supported.value) return '学习通同步仅支持 ClassUp 安卓端，浏览器/桌面预览不可用。';
  if (loggedIn.value) {
    const saved = savedAtText.value ? `会话保存于 ${savedAtText.value}，` : '';
    return `${saved}登录态仅保存在本机（Android Keystore 加密），不保存账号密码。`;
  }
  if (statusLoading.value) return '正在检查本机登录状态…';
  return '登录后仅读取作业信息；密码在官方登录页手动输入，不会经过 ClassUp。';
});

type EmptyMode = '' | 'unsupported' | 'checking' | 'login' | 'syncing' | 'nosync' | 'filtered';

const emptyMode = computed<EmptyMode>(() => {
  if (!supported.value) return 'unsupported';
  if (statusLoading.value && !loggedIn.value && !snapshot.value) return 'checking';
  // 会话过期但本地仍有缓存快照时保留任务列表可见，上方账号卡引导重新登录
  if (!loggedIn.value && !hasData.value) return 'login';
  if (syncing.value && !hasData.value) return 'syncing';
  if (!hasData.value) return 'nosync';
  if (!visibleTasks.value.length) return 'filtered';
  return '';
});

const filteredEmptyTitle = computed(() => {
  if (activeTotal.value === 0) return `暂无${tabName.value}`;
  return `没有待完成的${tabName.value}`;
});

const filteredEmptyText = computed(() => {
  if (activeTotal.value === 0) {
    return `学习通当前没有返回${tabName.value}，或页面改版未解析到；可重新同步或查看上方同步提示。`;
  }
  return '已提交、已批阅或已过期的记录可在“全部”中查看。';
});

function scheduleFor(task: LearningTask) {
  return describeTaskSchedule(task, nowTick.value);
}

function toneFor(task: LearningTask) {
  return getTaskTone(task, nowTick.value);
}

function statusFor(task: LearningTask) {
  return getTaskStatusLabel(task, nowTick.value);
}

function pendingFor(task: LearningTask) {
  return isPendingTask(task, nowTick.value);
}

function toggleSort() {
  sortOrder.value = sortOrder.value === 'asc' ? 'desc' : 'asc';
}

function showAllTasks() {
  filter.value = 'all';
}

// ------------------------------------------------------------------ 页面生命周期（锁滚动 / Esc / 计时刷新）

function lockBody() {
  if (typeof document === 'undefined' || bodyLocked) return;
  previousBodyOverflow = document.body.style.overflow;
  document.body.style.overflow = 'hidden';
  bodyLocked = true;
}

function releaseBody() {
  if (typeof document === 'undefined' || !bodyLocked) return;
  document.body.style.overflow = previousBodyOverflow;
  bodyLocked = false;
}

function startTicker() {
  nowTick.value = Date.now();
  if (typeof window === 'undefined' || tickTimer !== null) return;
  tickTimer = window.setInterval(() => {
    nowTick.value = Date.now();
  }, 30_000);
}

function stopTicker() {
  if (tickTimer !== null && typeof window !== 'undefined') {
    window.clearInterval(tickTimer);
  }
  tickTimer = null;
}

function bindKeys() {
  if (typeof window === 'undefined' || keyHandler) return;
  keyHandler = (event: KeyboardEvent) => {
    if (event.key !== 'Escape') return;
    event.preventDefault();
    if (confirmingLogout.value) {
      confirmingLogout.value = false;
      return;
    }
    requestClose();
  };
  window.addEventListener('keydown', keyHandler);
}

function unbindKeys() {
  if (typeof window !== 'undefined' && keyHandler) {
    window.removeEventListener('keydown', keyHandler);
  }
  keyHandler = null;
}

function requestClose() {
  if (confirmingLogout.value) {
    confirmingLogout.value = false;
    return;
  }
  if (props.embedded) return;
  emit('update:open', false);
  emit('close');
}

function loadCacheIfNeeded() {
  if (snapshot.value) return;
  const cached = loadLearningCache(platformId.value);
  if (cached) {
    snapshot.value = cached;
    fromCache.value = true;
  }
}

// ------------------------------------------------------------------ 登录态 / 登录 / 退出

async function refreshStatus(autoSync: boolean) {
  statusLoading.value = true;
  try {
    const status = await activeAdapter.value.status();
    supported.value = status.supported;
    loggedIn.value = status.loggedIn;
    savedAt.value = status.savedAt ?? null;
    if (status.supported && status.loggedIn && autoSync && !snapshot.value && !syncing.value && !autoSyncTried) {
      autoSyncTried = true;
      void syncTasks();
    }
  } catch (err) {
    const info = parseLearningError(err, '无法读取登录状态，请稍后重试');
    if (info.code === 'UNSUPPORTED_PLATFORM') {
      supported.value = false;
      loggedIn.value = false;
    } else if (!info.authExpired) {
      error.value = info.message;
    }
  } finally {
    statusLoading.value = false;
  }
}

async function handleLogin() {
  if (loggingIn.value || !supported.value) return;
  error.value = '';
  notice.value = '';
  loggingIn.value = true;
  try {
    const status = await activeAdapter.value.login();
    supported.value = status.supported;
    loggedIn.value = status.loggedIn;
    savedAt.value = status.savedAt ?? null;
    if (status.loggedIn) {
      autoSyncTried = true;
      await syncTasks();
    } else {
      notice.value = '未检测到登录成功，已取消登录。';
    }
  } catch (err) {
    const info = parseLearningError(err, '登录失败，请稍后重试');
    if (info.code === 'UNSUPPORTED_PLATFORM') {
      supported.value = false;
    } else {
      error.value = info.message;
    }
  } finally {
    loggingIn.value = false;
  }
}

async function handleLogout() {
  if (loggingOut.value || syncing.value) return;
  loggingOut.value = true;
  error.value = '';
  notice.value = '';
  try {
    await activeAdapter.value.logout();
    loggedIn.value = false;
    savedAt.value = null;
    snapshot.value = null;
    fromCache.value = false;
    confirmingLogout.value = false;
    autoSyncTried = false;
    clearLearningCache(platformId.value);
    activeTab.value = 'homework';
    filter.value = 'pending';
    sortOrder.value = 'asc';
    notice.value = '已退出登录，并清除本机登录态与缓存任务。';
  } catch (err) {
    error.value = parseLearningError(err, '退出登录失败，请稍后重试').message;
  } finally {
    loggingOut.value = false;
  }
}

// ------------------------------------------------------------------ 同步 / 打开原页

async function syncTasks() {
  if (syncing.value || !supported.value) return;
  if (!loggedIn.value && !loggingIn.value) {
    error.value = '请先登录学习通，再同步作业。';
    return;
  }
  syncing.value = true;
  error.value = '';
  notice.value = '';
  try {
    const result = await activeAdapter.value.fetchTasks({ maxCourses: 20 });
    const filteredSnapshot = {
      ...result,
      tasks: result.tasks.filter((task) => task.type === 'homework'),
    };
    snapshot.value = filteredSnapshot;
    fromCache.value = false;
    loggedIn.value = true;
    supported.value = true;
    autoSyncTried = true;
    saveLearningCache(filteredSnapshot);
    // 诊断日志：只记数量与 warnings，不记课程名/任务标题等正文
    logDiagnostics('learning', result.warnings.length ? 'warn' : 'info', '同步完成', {
      code: 'sync-ok',
      extra: {
        courses: result.courses.length,
        homeworks: result.tasks.filter((t) => t.type === 'homework').length,
        warnings: result.warnings.length,
      },
    });
    for (const warning of result.warnings.slice(0, 5)) {
      logDiagnostics('learning', 'warn', warning, { code: 'sync-warning' });
    }
  } catch (err) {
    const info = parseLearningError(err, '同步失败，请稍后重试');
    error.value = info.message;
    logDiagnostics('learning', 'error', '同步失败', {
      code: info.code || 'sync-failed',
      extra: { authExpired: !!info.authExpired },
    });
    if (info.code === 'UNSUPPORTED_PLATFORM') {
      supported.value = false;
    }
    if (info.authExpired) {
      // 原生已清除失效会话；保留缓存供参考（重新登录后同步会覆盖），账号卡切回未登录引导登录。
      loggedIn.value = false;
      savedAt.value = null;
    }
  } finally {
    syncing.value = false;
  }
}

async function handleOpenTask(task: LearningTask) {
  if (openingId.value || !supported.value) return;
  if (!task.url) {
    error.value = '该任务没有可打开的原页链接（可能页面改版或未返回链接），请前往学习通 App 查看。';
    return;
  }
  error.value = '';
  openingId.value = task.id;
  try {
    await activeAdapter.value.openTask(task);
  } catch (err) {
    const info = parseLearningError(err, '打开任务页面失败，请稍后重试');
    error.value = info.message;
    logDiagnostics('learning', 'error', '打开任务页失败', {
      code: info.code || 'open-task-failed',
      extra: { type: task.type },
    });
    if (info.authExpired) {
      loggedIn.value = false;
      savedAt.value = null;
    }
  } finally {
    openingId.value = '';
  }
}

function retryAfterError() {
  if (!supported.value) return;
  if (!loggedIn.value) {
    void handleLogin();
    return;
  }
  void syncTasks();
}

/**
 * 「反馈此问题」：把当前同步结果的规模与 warnings 数量作为上下文带给反馈面板，
 * 具体日志正文由 diagnostics.ts 统一脱敏，这里只传能帮助定位的摘要。
 */
function emitFeedback() {
  const parts = [
    '学习通同步后作业读取不完整',
    snapshot.value
      ? `作业 ${snapshot.value.tasks.filter((t) => t.type === 'homework').length} 条`
      : '未同步',
    warnings.value.length ? `提示 ${warnings.value.length} 条` : '',
  ].filter(Boolean);
  emit('feedback', `${parts.join('，')}。补充说明：`);
}

// ------------------------------------------------------------------ 打开/关闭

function activate() {
  error.value = '';
  notice.value = '';
  confirmingLogout.value = false;
  warningsExpanded.value = false;
  autoSyncTried = false;
  loadCacheIfNeeded();
  if (!props.embedded) lockBody();
  startTicker();
  if (!props.embedded) bindKeys();
  void refreshStatus(true);
}

function deactivate() {
  confirmingLogout.value = false;
  releaseBody();
  stopTicker();
  unbindKeys();
}

watch(
  () => props.open,
  (isOpen) => {
    if (isOpen) activate();
    else deactivate();
  },
  { immediate: true },
);

onBeforeUnmount(() => {
  deactivate();
});
</script>

<template>
  <Teleport to="body" :disabled="embedded">
    <div
      v-if="open"
      class="learning-overlay"
      :class="{ embedded }"
      role="presentation"
      @click.self="!embedded && requestClose()"
    >
      <section
        class="learning-sheet"
        :role="embedded ? 'region' : 'dialog'"
        :aria-modal="embedded ? undefined : 'true'"
        aria-labelledby="learning-sheet-title"
      >
        <header class="sheet-head">
          <div class="sheet-head-main">
            <div class="sheet-kicker">
              <span class="kicker-dot" aria-hidden="true"></span>
              <span>{{ adapterName }} · 只读同步</span>
            </div>
            <h2 id="learning-sheet-title" class="sheet-title">学习中心</h2>
          </div>
          <button
            v-if="!embedded"
            type="button"
            class="icon-btn"
            aria-label="关闭学习中心"
            @click="requestClose"
          >
            ×
          </button>
        </header>

        <div class="sheet-body">
          <!-- 只读声明：界面明确“仅读取作业信息” -->
          <div class="readonly-banner" role="note">
            <span class="readonly-pill">只读</span>
            <div class="readonly-text">
              <strong>仅读取作业信息</strong>
            </div>
          </div>

          <!-- 账号与同步状态 -->
          <section class="account-card" aria-label="学习通账号与同步状态">
            <div class="account-main">
              <div class="account-line">
                <span
                  class="status-dot"
                  :class="{
                    online: loggedIn && supported,
                    offline: !loggedIn || !supported,
                    checking: statusLoading && !loggedIn && supported,
                  }"
                  aria-hidden="true"
                ></span>
                <strong class="account-title">{{ accountTitle }}</strong>
                <span v-if="fromCache && hasData" class="tag tag-cache">本机缓存</span>
              </div>
              <p class="account-sub">{{ accountSub }}</p>
              <p class="account-meta">
                <span>{{ lastSyncText }}</span>
                <template v-if="courseSummary">
                  <span class="meta-dot" aria-hidden="true">·</span>
                  <span>{{ courseSummary }}</span>
                </template>
              </p>
            </div>

            <div class="account-actions">
              <template v-if="supported">
                <template v-if="loggedIn">
                  <button
                    type="button"
                    class="btn primary"
                    :disabled="syncing || loggingIn || loggingOut"
                    @click="syncTasks"
                  >
                    <span v-if="syncing" class="spinner" aria-hidden="true"></span>
                    {{ syncing ? '同步中…' : hasSynced ? '重新同步' : '同步任务' }}
                  </button>
                  <button
                    type="button"
                    class="btn subtle"
                    :disabled="loggingOut || syncing"
                    @click="confirmingLogout = true"
                  >
                    退出登录
                  </button>
                </template>
                <template v-else>
                  <button
                    type="button"
                    class="btn primary"
                    :disabled="loggingIn || statusLoading"
                    @click="handleLogin"
                  >
                    <span v-if="loggingIn" class="spinner" aria-hidden="true"></span>
                    {{ loggingIn ? '等待登录…' : '登录学习通' }}
                  </button>
                </template>
              </template>
              <span v-else class="unsupported-tag">仅安卓端可用</span>
            </div>

            <div v-if="confirmingLogout" class="confirm-row">
              <p>退出将清除本机学习通登录态与缓存任务，确定退出？</p>
              <div class="confirm-actions">
                <button type="button" class="btn small" :disabled="loggingOut" @click="confirmingLogout = false">取消</button>
                <button type="button" class="btn small danger" :disabled="loggingOut" @click="handleLogout">
                  {{ loggingOut ? '退出中…' : '确认退出' }}
                </button>
              </div>
            </div>
          </section>

          <p v-if="notice" class="notice" role="status">{{ notice }}</p>

          <div v-if="error" class="error-box" role="alert">
            <p class="error-text">{{ error }}</p>
            <div class="error-actions">
              <button
                v-if="supported"
                type="button"
                class="btn small primary"
                :disabled="syncing || loggingIn"
                @click="retryAfterError"
              >
                {{ loggedIn ? '重试同步' : '去登录' }}
              </button>
              <button type="button" class="link-btn" @click="error = ''">知道了</button>
            </div>
          </div>

          <div v-if="warnings.length" class="warn-box" role="note">
            <div class="warn-head">
              <strong>同步提示（{{ warnings.length }}）</strong>
              <button v-if="hasWarningsMore" type="button" class="link-btn" @click="warningsExpanded = !warningsExpanded">
                {{ warningsExpanded ? '收起' : '展开全部' }}
              </button>
            </div>
            <ul class="warn-list">
              <li v-for="(w, i) in visibleWarnings" :key="i">{{ w }}</li>
            </ul>
            <p class="warn-feedback">
              <span>读不到作业信息？</span>
              <button type="button" class="link-btn" @click="emitFeedback">
                反馈此问题
              </button>
            </p>
          </div>

          <!-- 任务区 -->
          <section class="tasks-section" aria-label="作业">
            <div class="tabs" role="tablist" aria-label="任务类型">
              <button
                v-for="tab in tabs"
                :key="tab.type"
                type="button"
                role="tab"
                class="tab-btn"
                :class="{ active: activeTab === tab.type }"
                :aria-selected="activeTab === tab.type"
                @click="activeTab = tab.type"
              >
                {{ tab.label }}
                <span class="tab-count" :class="{ zero: counts[tab.type].pending === 0 }">
                  {{ counts[tab.type].pending }}
                </span>
              </button>
            </div>

            <div class="toolbar">
              <div class="segmented" role="group" aria-label="任务筛选">
                <button
                  type="button"
                  class="seg-btn"
                  :class="{ active: filter === 'pending' }"
                  :aria-pressed="filter === 'pending'"
                  @click="filter = 'pending'"
                >
                  待完成
                </button>
                <button
                  type="button"
                  class="seg-btn"
                  :class="{ active: filter === 'all' }"
                  :aria-pressed="filter === 'all'"
                  @click="filter = 'all'"
                >
                  全部
                </button>
              </div>
              <button
                type="button"
                class="sort-btn"
                :aria-label="sortOrder === 'asc' ? '当前最早优先，点击切换为最晚优先' : '当前最晚优先，点击切换为最早优先'"
                @click="toggleSort"
              >
                <span class="sort-label">{{ activeTab === 'homework' ? '按截止时间' : '按开始时间' }}</span>
                <span class="sort-value">{{ sortOrder === 'asc' ? '最早优先 ↑' : '最晚优先 ↓' }}</span>
              </button>
            </div>

            <!-- 空态 / 登录引导 / 加载态 -->
            <div v-if="emptyMode" class="state-card">
              <template v-if="emptyMode === 'unsupported'">
                <p class="state-title">当前环境不支持学习通同步</p>
                <p class="state-text">请在 ClassUp 安卓端使用学习中心；浏览器/桌面预览仅用于开发调试。</p>
              </template>

              <template v-else-if="emptyMode === 'checking'">
                <span class="spinner brand" aria-hidden="true"></span>
                <p class="state-title">正在检查登录状态…</p>
                <p class="state-text">只读取本机登录态，不会上传任何信息。</p>
              </template>

              <template v-else-if="emptyMode === 'login'">
                <p class="state-title">登录{{ adapterName }}后开始同步</p>
                <p class="state-text">
                  登录仅用于读取作业信息。账号密码、验证码或扫码都在官方登录页手动完成，ClassUp 不会收集或保存你的密码。
                </p>
                <div class="state-actions">
                  <button
                    type="button"
                    class="btn primary"
                    :disabled="loggingIn || statusLoading"
                    @click="handleLogin"
                  >
                    <span v-if="loggingIn" class="spinner" aria-hidden="true"></span>
                    {{ loggingIn ? '等待登录…' : '登录学习通' }}
                  </button>
                </div>
                <p class="state-hint">登录窗口支持账号密码、验证码、扫码或学校 SSO（以学习通官方页面为准）。</p>
              </template>

              <template v-else-if="emptyMode === 'syncing'">
                <div v-if="skeleton" class="state-skeleton" aria-hidden="true">
                  <i /><i /><i />
                </div>
                <span v-else class="spinner brand" aria-hidden="true"></span>
                <p class="state-title">正在同步作业…</p>
                <p class="state-text">最多读取最近 20 门课程（上限 30 门），并自动限制请求频率，请稍候。</p>
              </template>

              <template v-else-if="emptyMode === 'nosync'">
                <p class="state-title">{{ hasSynced ? '没有同步到作业' : '还没有同步数据' }}</p>
                <p class="state-text">
                  {{
                    hasSynced
                      ? '学习通当前没有返回作业，或页面改版未解析到；可查看上方“同步提示”或稍后重新同步。'
                      : '点击同步后，会读取你最近 20 门课程的作业（只读，上限 30 门）。'
                  }}
                </p>
                <div class="state-actions">
                  <button type="button" class="btn primary" :disabled="syncing" @click="syncTasks">
                    <span v-if="syncing" class="spinner" aria-hidden="true"></span>
                    {{ syncing ? '同步中…' : hasSynced ? '重新同步' : '立即同步' }}
                  </button>
                </div>
              </template>

              <template v-else-if="emptyMode === 'filtered'">
                <p class="state-title">{{ filteredEmptyTitle }}</p>
                <p class="state-text">{{ filteredEmptyText }}</p>
                <div class="state-actions">
                  <button v-if="activeTotal > 0" type="button" class="btn primary" @click="showAllTasks">
                    查看全部（{{ activeTotal }}）
                  </button>
                  <button type="button" class="btn" :disabled="syncing" @click="syncTasks">
                    <span v-if="syncing" class="spinner brand" aria-hidden="true"></span>
                    {{ syncing ? '同步中…' : '重新同步' }}
                  </button>
                </div>
              </template>
            </div>

            <!-- 任务列表 -->
            <ul v-else class="task-list">
              <li v-for="task in visibleTasks" :key="task.id">
                <button
                  type="button"
                  class="task-card"
                  :class="['tone-' + toneFor(task), { done: !pendingFor(task), opening: openingId === task.id }]"
                  :disabled="openingId === task.id"
                  :aria-label="`作业：${task.title}，${statusFor(task)}，点击只读查看原页`"
                  @click="handleOpenTask(task)"
                >
                  <div class="task-top">
                    <span class="task-title">{{ task.title }}</span>
                    <span class="task-status" :class="'tone-' + toneFor(task)">{{ statusFor(task) }}</span>
                  </div>
                  <div class="task-meta">
                    <span class="task-course">{{ task.courseName || '未标注课程' }}</span>
                    <span class="task-flag">{{ task.dueEstimated ? '按剩余时间估算' : '作业' }}</span>
                  </div>
                  <div class="task-time" :class="{ overdue: scheduleFor(task).overdue }">
                    <span class="time-primary">{{ scheduleFor(task).primary }}</span>
                    <span v-if="scheduleFor(task).secondary" class="time-secondary">{{ scheduleFor(task).secondary }}</span>
                  </div>
                  <div class="task-foot">
                    <span class="task-foot-hint">只读查看，不自动答题/提交</span>
                    <span class="task-open">{{ openingId === task.id ? '打开中…' : '查看原页 ›' }}</span>
                  </div>
                </button>
              </li>
            </ul>
          </section>

          <p class="sheet-footnote">
            数据来自{{ adapterName }}网页端只读接口，可能因页面改版而不完整，请以官方页面为准。
            任务缓存保存在本机 localStorage，仅含标题 / 课程 / 时间 / 状态 / 链接，不保存 Cookie 或密码。
          </p>
        </div>
      </section>
    </div>
  </Teleport>
</template>

<style scoped>
/* 样式自包含：颜色优先复用 App.vue/styles.css 的 CSS 变量，变量缺失时用 ClassUp 主色兜底。
   不依赖 App.vue 的弹窗/按钮 class，避免耦合；z-index 高于 App 现有 overlay(10)。 */

.learning-overlay {
  position: fixed;
  inset: 0;
  z-index: 40;
  display: flex;
  align-items: flex-end;
  justify-content: center;
  background: rgba(20, 25, 40, 0.45);
  animation: learning-overlay-in 160ms ease-out;
}

/* 嵌入模式：作为底部「学习」页签的整页内容，不再使用 fixed 遮罩 */
.learning-overlay.embedded {
  position: relative;
  inset: auto;
  z-index: auto;
  flex: 1;
  min-height: 0;
  width: 100%;
  height: 100%;
  align-items: stretch;
  justify-content: stretch;
  background: transparent;
  animation: none;
}

.learning-overlay.embedded .learning-sheet {
  width: 100%;
  max-width: none;
  height: 100%;
  max-height: none;
  border-radius: 0;
  box-shadow: none;
  padding-bottom: 0;
  animation: none;
}

.learning-sheet {
  width: 100%;
  max-width: 540px;
  height: min(92vh, 860px);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--bg, #f5f6f8);
  color: var(--text, #1f2430);
  border-radius: 20px 20px 0 0;
  box-shadow: 0 -12px 40px rgba(15, 23, 42, 0.18);
  padding-bottom: env(safe-area-inset-bottom, 0px);
  animation: learning-sheet-in 240ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

@media (min-width: 640px) {
  .learning-overlay {
    align-items: center;
    padding: 24px;
  }

  .learning-sheet {
    height: min(88vh, 800px);
    border-radius: 20px;
    box-shadow: 0 18px 50px rgba(0, 0, 0, 0.22);
    padding-bottom: 0;
  }

  .learning-overlay.embedded {
    align-items: stretch;
    padding: 0;
  }

  .learning-overlay.embedded .learning-sheet {
    height: 100%;
    border-radius: 0;
    box-shadow: none;
  }
}

.sheet-head {
  flex: none;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  padding: 14px 14px 12px 16px;
  background: var(--surface, #ffffff);
  border-bottom: 1px solid var(--line, #e9ebf0);
}

.sheet-head-main {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.sheet-kicker {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 11px;
  line-height: 1.2;
  color: var(--muted, #8a90a0);
}

.kicker-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand, #4f8cff);
  flex: none;
}

.sheet-title {
  margin: 0;
  font-size: 18px;
  font-weight: 700;
  letter-spacing: 0.01em;
  color: var(--text, #1f2430);
}

.icon-btn {
  flex: none;
  width: 34px;
  height: 34px;
  margin-top: 2px;
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: #f2f4f7;
  color: #5a6275;
  font: inherit;
  font-size: 20px;
  line-height: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
}

.sheet-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
  overscroll-behavior: contain;
  padding: 12px 14px 18px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

/* 只读声明 */
.readonly-banner {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid var(--brand-border, rgba(79, 140, 255, 0.28));
  border-radius: 12px;
  background: var(--brand-soft, rgba(79, 140, 255, 0.12));
}

.readonly-pill {
  flex: none;
  padding: 2px 7px;
  border-radius: 999px;
  background: var(--brand, #4f8cff);
  color: #fff;
  font-size: 10px;
  font-weight: 700;
  line-height: 1.5;
  letter-spacing: 0.04em;
}

.readonly-text {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.readonly-text strong {
  font-size: 12px;
  font-weight: 600;
  color: #27456f;
  line-height: 1.4;
}

.readonly-text p {
  margin: 0;
  font-size: 11px;
  line-height: 1.55;
  color: #4f607a;
}

/* 账号卡 */
.account-card {
  display: flex;
  flex-direction: column;
  gap: 9px;
  padding: 12px;
  border-radius: 14px;
  background: var(--surface, #ffffff);
  box-shadow: 0 4px 14px rgba(15, 23, 42, 0.04);
}

.account-main {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.account-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.status-dot {
  flex: none;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #b8bfcc;
}

.status-dot.online {
  background: #2f9e6b;
  box-shadow: 0 0 0 3px rgba(47, 158, 107, 0.14);
}

.status-dot.checking {
  background: #f0b429;
}

.account-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--text, #1f2430);
}

.tag {
  flex: none;
  padding: 2px 6px;
  border-radius: 6px;
  font-size: 10px;
  line-height: 1.4;
  font-weight: 600;
}

.tag-cache {
  color: #8a5a00;
  background: #fff3d6;
}

.account-sub {
  margin: 0;
  font-size: 11px;
  line-height: 1.55;
  color: var(--muted, #8a90a0);
  word-break: break-word;
}

.account-meta {
  margin: 0;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  font-size: 11px;
  line-height: 1.4;
  color: #6d7484;
  font-variant-numeric: tabular-nums;
}

.meta-dot {
  color: #c2c7d1;
}

.account-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.unsupported-tag {
  font-size: 11px;
  color: var(--muted, #8a90a0);
  padding: 5px 8px;
  border-radius: 8px;
  background: #f2f4f7;
}

/* 按钮：风格对齐 App.vue 的 .btn，但本组件 scoped 自包含 */
.btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 36px;
  padding: 8px 13px;
  border-radius: 10px;
  border: 1px solid var(--line, #e9ebf0);
  background: #fff;
  color: var(--text, #1f2430);
  font: inherit;
  font-size: 13px;
  line-height: 1.2;
  cursor: pointer;
  text-decoration: none;
  white-space: nowrap;
}

.btn.primary {
  background: var(--brand, #4f8cff);
  border-color: var(--brand, #4f8cff);
  color: #fff;
  font-weight: 600;
}

.btn.subtle {
  background: #f7f8fa;
  color: #5a6275;
}

.btn.danger {
  background: #fff;
  border-color: #f0c4c4;
  color: #d64545;
}

.btn.small {
  min-height: 30px;
  padding: 6px 10px;
  font-size: 12px;
  border-radius: 8px;
}

.btn:disabled {
  opacity: 0.55;
  cursor: default;
}

.link-btn {
  padding: 0;
  border: 0;
  background: none;
  color: var(--brand, #4f8cff);
  font: inherit;
  font-size: 12px;
  line-height: 1.5;
  text-decoration: underline;
  text-underline-offset: 2px;
  cursor: pointer;
}

.link-btn:disabled {
  opacity: 0.6;
  cursor: default;
}

.spinner {
  flex: none;
  width: 12px;
  height: 12px;
  border: 2px solid rgba(255, 255, 255, 0.45);
  border-top-color: #fff;
  border-radius: 50%;
  animation: learning-spin 0.8s linear infinite;
}

.spinner.brand {
  width: 20px;
  height: 20px;
  border-color: rgba(79, 140, 255, 0.22);
  border-top-color: var(--brand, #4f8cff);
}

.state-skeleton {
  display: flex;
  flex-direction: column;
  gap: 7px;
  width: min(100%, 280px);
  margin: 4px 0 2px;
}

.state-skeleton i {
  display: block;
  height: 13px;
  border-radius: 999px;
  background: linear-gradient(
    90deg,
    rgba(79, 140, 255, 0.1) 0%,
    rgba(79, 140, 255, 0.24) 45%,
    rgba(79, 140, 255, 0.1) 100%
  );
  background-size: 220% 100%;
  animation: learning-skeleton-pulse 1.25s ease-in-out infinite;
}

.state-skeleton i:nth-child(2) { width: 78%; }
.state-skeleton i:nth-child(3) { width: 56%; }

@keyframes learning-skeleton-pulse {
  0%, 100% { background-position: 100% 0; opacity: 0.62; }
  50% { background-position: 0 0; opacity: 1; }
}

.confirm-row {
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding-top: 9px;
  border-top: 1px solid var(--line, #e9ebf0);
}

.confirm-row p {
  margin: 0;
  font-size: 11px;
  line-height: 1.5;
  color: #6d7484;
}

.confirm-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

/* 提示 / 错误 / 警告 */
.notice {
  margin: 0;
  padding: 0 2px;
  font-size: 12px;
  line-height: 1.5;
  color: #2f7d4f;
}

.error-box {
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding: 10px 12px;
  border: 1px solid #f4d1d1;
  border-radius: 12px;
  background: #fff6f6;
}

.error-text {
  margin: 0;
  font-size: 12px;
  line-height: 1.55;
  color: #b23a3a;
  word-break: break-word;
}

.error-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.warn-box {
  padding: 9px 12px 10px;
  border: 1px solid #f2e2bd;
  border-radius: 12px;
  background: #fff9ec;
  color: #7a5a12;
}

.warn-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
}

.warn-head strong {
  font-weight: 600;
}

.warn-list {
  margin: 5px 0 0;
  padding-left: 16px;
  font-size: 11px;
  line-height: 1.6;
}

/* 「反馈此问题」：读不到作业时的自助反馈入口，随提示一起出现 */
.warn-feedback {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 6px 0 0;
  font-size: 11px;
  color: #7a5a12;
  flex-wrap: wrap;
}

.warn-feedback .link-btn {
  color: #8a5a00;
  font-weight: 600;
}

.warn-list li + li {
  margin-top: 2px;
}

/* 任务区 */
.tasks-section {
  display: flex;
  flex-direction: column;
}

.tabs {
  display: flex;
  gap: 3px;
  padding: 3px;
  border-radius: 12px;
  background: #e9ecf2;
}

.tab-btn {
  flex: 1;
  min-width: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 8px 6px;
  border: 0;
  border-radius: 9px;
  background: transparent;
  color: #6d7484;
  font: inherit;
  font-size: 13px;
  line-height: 1.2;
  cursor: pointer;
}

.tab-btn.active {
  background: #fff;
  color: var(--text, #1f2430);
  font-weight: 600;
  box-shadow: 0 1px 4px rgba(15, 23, 42, 0.1);
}

.tab-count {
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 999px;
  background: var(--brand, #4f8cff);
  color: #fff;
  font-size: 10px;
  font-weight: 700;
  line-height: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-variant-numeric: tabular-nums;
}

.tab-btn:not(.active) .tab-count:not(.zero) {
  background: var(--brand-soft, rgba(79, 140, 255, 0.12));
  color: var(--brand, #4f8cff);
}

.tab-count.zero {
  background: #dfe3ea;
  color: #8a90a0;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}

.segmented {
  display: inline-flex;
  gap: 2px;
  padding: 2px;
  border: 1px solid var(--line, #e9ebf0);
  border-radius: 10px;
  background: #f2f4f7;
}

.seg-btn {
  padding: 6px 12px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--muted, #8a90a0);
  font: inherit;
  font-size: 12px;
  line-height: 1.2;
  white-space: nowrap;
  cursor: pointer;
}

.seg-btn.active {
  background: var(--brand, #4f8cff);
  color: #fff;
  font-weight: 600;
  box-shadow: 0 1px 4px rgba(15, 23, 42, 0.12);
}

.sort-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 10px;
  border: 1px solid var(--line, #e9ebf0);
  border-radius: 10px;
  background: #fff;
  color: var(--text, #1f2430);
  font: inherit;
  font-size: 12px;
  line-height: 1.2;
  cursor: pointer;
  white-space: nowrap;
}

.sort-label {
  color: var(--muted, #8a90a0);
}

.sort-value {
  color: var(--brand, #4f8cff);
  font-weight: 600;
}

/* 空态 / 加载 */
.state-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
  padding: 22px 16px;
  border: 1px solid var(--line, #e9ebf0);
  border-radius: 14px;
  background: var(--surface, #ffffff);
  text-align: center;
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.03);
}

.state-title {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.45;
  color: var(--text, #1f2430);
}

.state-text {
  margin: 0;
  max-width: 330px;
  font-size: 12px;
  line-height: 1.6;
  color: #6d7484;
}

.state-hint {
  margin: 0;
  max-width: 330px;
  font-size: 11px;
  line-height: 1.5;
  color: var(--muted, #8a90a0);
}

.state-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 8px;
  margin-top: 4px;
}

/* 任务列表 */
.task-list {
  list-style: none;
  margin: 10px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.task-card {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 11px 12px;
  border: 1px solid var(--line, #e9ebf0);
  border-left: 3px solid var(--brand, #4f8cff);
  border-radius: 14px;
  background: var(--surface, #ffffff);
  color: var(--text, #1f2430);
  font: inherit;
  text-align: left;
  cursor: pointer;
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.03);
  overflow: hidden;
}

.task-card.tone-overdue {
  border-left-color: #e05353;
}

.task-card.tone-done {
  border-left-color: #c7ccd6;
  background: #fbfbfc;
}

.task-card.done .task-title {
  color: #5a6275;
}

.task-card:active {
  transform: none;
  opacity: 0.92;
}

.task-card:disabled {
  opacity: 0.68;
  cursor: default;
}

.task-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.task-title {
  flex: 1;
  min-width: 0;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.45;
  word-break: break-word;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.task-status {
  flex: none;
  max-width: 46%;
  padding: 3px 7px;
  border-radius: 8px;
  font-size: 10px;
  font-weight: 600;
  line-height: 1.35;
  text-align: center;
  word-break: break-word;
}

.task-status.tone-pending {
  color: var(--brand, #4f8cff);
  background: var(--brand-soft, rgba(79, 140, 255, 0.12));
}

.task-status.tone-overdue {
  color: #c43c3c;
  background: #fdecec;
}

.task-status.tone-done {
  color: #2f7d4f;
  background: #edf7f0;
}

.task-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 11px;
  line-height: 1.4;
  color: #6d7484;
}

.task-course {
  min-width: 0;
  max-width: 100%;
  overflow-wrap: anywhere;
}

.task-flag {
  flex: none;
  padding: 1px 6px;
  border-radius: 6px;
  background: #f2f4f7;
  color: #6d7484;
  font-size: 10px;
  line-height: 1.5;
}

.task-time {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-variant-numeric: tabular-nums;
}

.time-primary {
  font-size: 12px;
  font-weight: 500;
  line-height: 1.45;
  color: #2b3342;
}

.time-secondary {
  font-size: 11px;
  line-height: 1.45;
  color: var(--muted, #8a90a0);
}

.task-time.overdue .time-primary {
  color: #c43c3c;
}

.task-time.overdue .time-secondary {
  color: #c98080;
}

.task-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-top: 1px;
  font-size: 11px;
  line-height: 1.4;
}

.task-foot-hint {
  color: var(--muted, #8a90a0);
}

.task-open {
  flex: none;
  color: var(--brand, #4f8cff);
  font-weight: 600;
}

.sheet-footnote {
  margin: 2px 0 0;
  padding: 0 4px;
  font-size: 10.5px;
  line-height: 1.65;
  text-align: center;
  color: #9aa0ad;
}

/* 焦点可见性 & 动效降级 */
.learning-sheet button:focus-visible {
  outline: 2px solid var(--brand-ring, rgba(79, 140, 255, 0.25));
  outline-offset: 2px;
}

@keyframes learning-overlay-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

@keyframes learning-sheet-in {
  from {
    opacity: 0;
    transform: translateY(24px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@keyframes learning-spin {
  to {
    transform: rotate(360deg);
  }
}

@media (prefers-reduced-motion: reduce) {
  .learning-overlay,
  .learning-sheet,
  .spinner {
    animation-duration: 0.01ms !important;
    animation-iteration-count: 1 !important;
  }
}
</style>
