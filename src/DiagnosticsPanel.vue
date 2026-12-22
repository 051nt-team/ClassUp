<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import {
  buildFeedbackIssueUrl,
  buildFeedbackMailto,
  buildFeedbackReport,
  clearDiagnostics,
  diagnosticsCount,
  environmentSummary,
} from './diagnostics';
import { FEEDBACK_EMAIL } from './guide';
import { openExternal } from './external';
import { copyText } from './clipboard';

/**
 * 诊断与反馈 / 意见反馈面板。
 *
 * 流程：用户在 App 内遇到问题（如学习通考试信息读不到）→ 打开本面板 →
 * 查看脱敏后的诊断记录 → 补充说明 → 选择「邮件发送」或「提交 GitHub Issue」。
 *
 * `feedbackOnly` 轻量模式：标题/文案改为「意见反馈」，隐藏本机日志条数、报告预览与清空日志，
 * 发送/复制内容不带日志（includeLogs: false），仅带出环境与用户填写内容。
 *
 * 隐私：日志只保存在本机，只有这里的手动操作才会把内容带出设备；
 * 邮件收件人固定为作者邮箱，Issue 地址固定为项目仓库，不接受外部传入。
 *
 * 用法：
 * - 诊断与反馈：<DiagnosticsPanel v-model:open="showDiagnostics" :initial-note="..." />
 * - 意见反馈：<DiagnosticsPanel v-model:open="showFeedback" feedback-only initial-subject="意见反馈" />
 */
const props = withDefaults(
  defineProps<{
    open: boolean;
    /** 预填的补充说明（例如「考试信息读取失败」） */
    initialNote?: string;
    /** 预填的反馈主题 */
    initialSubject?: string;
    /** 轻量意见反馈模式：不展示/不携带本机日志，标题改为「意见反馈」 */
    feedbackOnly?: boolean;
  }>(),
  { initialNote: '', initialSubject: '', feedbackOnly: false },
);

const emit = defineEmits<{
  (e: 'update:open', value: boolean): void;
  (e: 'close'): void;
}>();

const note = ref('');
const subject = ref('');
const rating = ref(0);
const copied = ref(false);
let copiedTimer: number | undefined;
const error = ref('');
const busy = ref(false);
/** 本地日志不是响应式数据；用 revision 触发重新读取/生成报告（打开、清空后刷新） */
const revision = ref(0);

const count = computed(() => {
  if (props.feedbackOnly) return 0;
  void revision.value;
  return diagnosticsCount();
});
const environment = computed(() => environmentSummary());

/** 当前要带出的内容；feedbackOnly 时不带日志，主题缺省「意见反馈」 */
function currentInput(): {
  note: string;
  subject: string;
  includeLogs: boolean;
  rating: number;
} {
  return {
    note: note.value,
    subject: subject.value || (props.feedbackOnly ? '意见反馈' : ''),
    includeLogs: !props.feedbackOnly,
    rating: rating.value,
  };
}

const report = computed(() => {
  void revision.value;
  return buildFeedbackReport(currentInput());
});

watch(
  () => props.open,
  (open) => {
    if (!open) return;
    note.value = props.initialNote;
    subject.value = props.initialSubject || (props.feedbackOnly ? '意见反馈' : '');
    rating.value = 0;
    copied.value = false;
    error.value = '';
    revision.value += 1;
  },
  { immediate: true },
);

function close(): void {
  emit('update:open', false);
  emit('close');
}

async function writeClipboard(text: string): Promise<void> {
	await copyText(text);
}

async function copyAll(): Promise<void> {
  busy.value = true;
  error.value = '';
  try {
    await writeClipboard(report.value.text);
    copied.value = true;
    if (copiedTimer) window.clearTimeout(copiedTimer);
    copiedTimer = window.setTimeout(() => {
      copied.value = false;
      copiedTimer = undefined;
    }, 2000);
  } catch {
    error.value = props.feedbackOnly
      ? '复制失败，请稍后重试'
      : '复制失败，请长按上方文本框手动全选复制';
  } finally {
    busy.value = false;
  }
}

onBeforeUnmount(() => {
  if (copiedTimer) {
    window.clearTimeout(copiedTimer);
    copiedTimer = undefined;
  }
});

async function sendMail(): Promise<void> {
  busy.value = true;
  error.value = '';
  try {
    // 完整内容先放剪贴板：mailto 只能预填精简版，避免各邮件客户端 URL 过长截断；
    // feedbackOnly 时报告本身不含日志，复制内容与邮件正文一致。
    try {
      await writeClipboard(report.value.text);
      copied.value = true;
    } catch {
      copied.value = false;
    }
    const url = buildFeedbackMailto(currentInput());
    await openExternal(url);
  } catch (err) {
    // 没有邮件客户端时不能让用户卡住：先复制完整报告，再提示手动发送
    try {
      await writeClipboard(report.value.text);
      copied.value = true;
      error.value = props.feedbackOnly
        ? `没有找到邮件应用。内容已复制，可手动发送到 ${FEEDBACK_EMAIL}。`
        : `没有找到可用的邮件应用。诊断内容已复制，可以手动发送到 ${FEEDBACK_EMAIL}。`;
    } catch {
      error.value = props.feedbackOnly
        ? `无法打开邮件应用，请稍后重试；也可发送邮件到 ${FEEDBACK_EMAIL}。`
        : (err instanceof Error ? err.message : '无法打开邮件应用') +
          `，请手动复制上方内容发送到 ${FEEDBACK_EMAIL}`;
    }
  } finally {
    busy.value = false;
  }
}

async function sendIssue(): Promise<void> {
  busy.value = true;
  error.value = '';
  try {
    // 关键：GitHub 对 /issues/new 的 URL 长度很敏感（过长会返回 500，手机页面就是
    // “Looks like something went wrong!”）。完整内容先复制到剪贴板，URL 只带精简版，
    // 用户在 Issue 正文里长按粘贴即可补全；feedbackOnly 时不含日志，复制内容与正文一致。
    try {
      await writeClipboard(report.value.text);
      copied.value = true;
    } catch {
      copied.value = false;
    }
    const url = buildFeedbackIssueUrl(currentInput());
    await openExternal(url);
  } catch (err) {
    try {
      await writeClipboard(report.value.text);
      copied.value = true;
      error.value = props.feedbackOnly
        ? `无法打开 GitHub Issue 页面，内容已复制；也可改发邮件到 ${FEEDBACK_EMAIL}。`
        : `无法打开 GitHub Issue 页面，诊断内容已复制；也可以改发邮件到 ${FEEDBACK_EMAIL}。`;
    } catch {
      error.value = props.feedbackOnly
        ? '无法打开 GitHub Issue 页面，请稍后重试。'
        : (err instanceof Error ? err.message : '无法打开 GitHub Issue 页面') +
          '，请手动复制上方内容。';
    }
  } finally {
    busy.value = false;
  }
}

function clearAll(): void {
  clearDiagnostics();
  revision.value += 1;
  copied.value = false;
  error.value = '';
}
</script>

<template>
  <Teleport to="body">
    <Transition name="diag-fade">
      <div
        v-if="open"
        class="diag-overlay"
        role="dialog"
        aria-modal="true"
        aria-labelledby="diag-title"
        :aria-label="feedbackOnly ? '意见反馈' : undefined"
        :data-feedback-only="feedbackOnly ? 'true' : undefined"
        @click.self="close"
      >
        <div class="diag-sheet" :class="{ 'diag-sheet-feedback': feedbackOnly }">
          <header class="diag-head">
            <div class="diag-head-main">
              <span class="diag-kicker">{{ feedbackOnly ? '意见反馈' : '诊断 · 本机日志' }}</span>
              <h2 id="diag-title" class="diag-title">{{ feedbackOnly ? '意见反馈' : '诊断与反馈' }}</h2>
            </div>
            <button
              type="button"
              class="diag-close"
              :aria-label="feedbackOnly ? '关闭意见反馈' : '关闭诊断与反馈'"
              @click="close"
            >
              ×
            </button>
          </header>

          <div class="diag-body">
            <p v-if="feedbackOnly" class="diag-note">
              会带出当前环境和你填写的意见，<strong>不含账号、密码、Cookie、课表或任务正文</strong>。
              发送前会先复制到剪贴板；邮件/Issue 只预填你填写的内容。
            </p>
            <p v-else class="diag-note">
              日志只保存在本机，只有你点「邮件发送」或「提交 Issue」时才会带出。
              内容仅包含版本、错误码、步骤和数量，<strong>不含账号、密码、Cookie、课表或任务正文</strong>。
              发送前会先把<strong>完整日志复制到剪贴板</strong>；邮件/Issue 只预填最近几条，
              避免手机端 GitHub 链接过长报错，可在正文粘贴完整日志补充。
            </p>

            <div class="diag-meta">
              <span>{{ environment }}</span>
              <span v-if="!feedbackOnly" :class="count ? 'diag-count' : 'diag-count empty'">
                本机 {{ count }} 条记录
              </span>
            </div>

            <div v-if="feedbackOnly" class="diag-rating">
              <span class="diag-rating-label">给 ClassUp 打个分</span>
              <div class="diag-stars" role="group" aria-label="星级评分">
                <button
                  v-for="n in 5"
                  :key="n"
                  type="button"
                  class="diag-star"
                  :class="{ active: n <= rating }"
                  :aria-label="`${n} 星`"
                  :aria-pressed="rating === n"
                  @click="rating = n"
                >★</button>
              </div>
              <span class="diag-rating-value">{{ rating ? `${rating} / 5` : '点击星星评分' }}</span>
            </div>

            <label class="diag-field">
              <span>{{ feedbackOnly ? '主题' : '反馈主题' }}</span>
              <input
                v-model="subject"
                type="text"
                maxlength="60"
                :placeholder="feedbackOnly ? '意见反馈' : 'ClassUp 问题反馈'"
              />
            </label>

            <label class="diag-field">
              <span>{{ feedbackOnly ? '意见内容' : '补充说明（选填）' }}</span>
              <textarea
                v-model="note"
                :rows="feedbackOnly ? 5 : 3"
                maxlength="600"
                :placeholder="
                  feedbackOnly
                    ? '写下你的意见或建议（选填）'
                    : '例如：学习通同步后考试列表为空，作业正常'
                "
              ></textarea>
            </label>

            <label v-if="!feedbackOnly" class="diag-field">
              <span>将发送的内容（已脱敏）</span>
              <textarea
                class="diag-report"
                :value="report.text"
                rows="8"
                readonly
                spellcheck="false"
                @focus="($event.target as HTMLTextAreaElement).select()"
              ></textarea>
            </label>

            <p v-if="error" class="diag-error">{{ error }}</p>
            <p v-else-if="copied" class="diag-ok">
              {{ feedbackOnly ? '已复制' : '已复制到剪贴板' }}
            </p>

            <p v-if="!feedbackOnly && !count" class="diag-hint">
              目前还没有诊断记录。可以先复现一次问题（例如点一次「同步」），再来反馈。
            </p>
          </div>

          <footer class="diag-foot">
            <button
              v-if="!feedbackOnly"
              type="button"
              class="diag-btn ghost"
              :disabled="busy"
              @click="clearAll"
            >
              清空日志
            </button>
            <button type="button" class="diag-btn ghost" :disabled="busy" @click="copyAll">
              复制
            </button>
            <span class="diag-spacer" />
            <button type="button" class="diag-btn" :disabled="busy" @click="sendIssue">
              GitHub Issue
            </button>
            <button type="button" class="diag-btn primary" :disabled="busy" @click="sendMail">
              邮件发送
            </button>
          </footer>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.diag-overlay {
  position: fixed;
  inset: 0;
  z-index: 55;
  display: flex;
  align-items: flex-end;
  justify-content: center;
  background: rgba(16, 22, 36, 0.5);
  animation: diag-overlay-in 160ms ease-out;
}

.diag-sheet {
  display: flex;
  flex-direction: column;
  width: 100%;
  max-width: 540px;
  max-height: 90vh;
  overflow: hidden;
  border-radius: 20px 20px 0 0;
  background: var(--bg, #f5f6f8);
  color: var(--text, #1f2430);
  box-shadow: 0 -12px 40px rgba(15, 23, 42, 0.2);
  animation: diag-sheet-in 240ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

@media (min-width: 640px) {
  .diag-overlay {
    align-items: center;
    padding: 24px;
  }

  .diag-sheet {
    border-radius: 20px;
    height: min(88vh, 800px);
  }

  .diag-sheet.diag-sheet-feedback {
    height: auto;
    max-height: 88vh;
  }
}

.diag-head {
  flex: none;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  padding: 14px 14px 12px 16px;
  background: var(--surface, #fff);
  border-bottom: 1px solid var(--line, #e9ebf0);
}

.diag-head-main {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.diag-kicker {
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--brand, #4f8cff);
}

.diag-title {
  margin: 0;
  font-size: 17px;
  font-weight: 700;
}

.diag-close {
  width: 32px;
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 20px;
  line-height: 1;
  color: var(--muted, #7c8494);
  background: transparent;
  border: 0;
  border-radius: 50%;
  cursor: pointer;
}

.diag-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 12px 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  -webkit-overflow-scrolling: touch;
}

.diag-note {
  margin: 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--muted, #5c6472);
}

.diag-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 11px;
  color: var(--muted, #7c8494);
  flex-wrap: wrap;
}

.diag-rating {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding: 8px 10px;
  border: 1px solid var(--line, #e6e9ef);
  border-radius: 12px;
  background: rgba(79, 140, 255, 0.04);
}

.diag-rating-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--text, #1f2430);
}

.diag-stars {
  display: inline-flex;
  gap: 2px;
}

.diag-star {
  width: 30px;
  height: 30px;
  padding: 0;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--line, #dfe3eb);
  font-size: 24px;
  line-height: 1;
  cursor: pointer;
  transition: transform 120ms ease, color 120ms ease;
}

.diag-star.active {
  color: #f5a623;
}

.diag-star:active {
  transform: scale(0.9);
}

.diag-rating-value {
  margin-left: auto;
  font-size: 11px;
  color: var(--muted, #7c8494);
}

.diag-count {
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--brand-soft, rgba(79, 140, 255, 0.12));
  color: var(--brand, #4f8cff);
  font-weight: 600;
}

.diag-count.empty {
  background: rgba(15, 23, 42, 0.06);
  color: var(--muted, #7c8494);
  font-weight: 500;
}

.diag-field {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.diag-field > span {
  font-size: 12px;
  color: var(--muted, #5c6472);
}

.diag-field input,
.diag-field textarea {
  width: 100%;
  box-sizing: border-box;
  font: inherit;
  font-size: 13px;
  line-height: 1.5;
  padding: 9px 10px;
  color: var(--text, #1f2430);
  background: #fff;
  border: 1px solid var(--line, #e2e5ec);
  border-radius: 10px;
  resize: vertical;
}

.diag-field textarea.diag-report {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 11.5px;
  line-height: 1.55;
  color: #38414f;
  background: #fbfcfe;
}

.diag-error {
  margin: 0;
  font-size: 12px;
  line-height: 1.55;
  color: #c0392b;
}

.diag-ok {
  margin: 0;
  font-size: 12px;
  color: #1f8a52;
}

.diag-hint {
  margin: 0;
  font-size: 12px;
  line-height: 1.55;
  color: var(--muted, #7c8494);
}

.diag-foot {
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 10px 14px calc(12px + env(safe-area-inset-bottom, 0px));
  border-top: 1px solid var(--line, #e9ebf0);
  background: var(--surface, #fff);
}

.diag-spacer {
  flex: 1;
}

.diag-btn {
  font: inherit;
  font-size: 12.5px;
  line-height: 1;
  padding: 9px 13px;
  border-radius: 999px;
  border: 1px solid var(--line, #e2e5ec);
  background: #fff;
  color: var(--text, #1f2430);
  cursor: pointer;
}

.diag-btn:disabled {
  opacity: 0.55;
}

.diag-btn.ghost {
  border-color: transparent;
  background: transparent;
  color: var(--muted, #7c8494);
}

.diag-btn.primary {
  border-color: transparent;
  background: var(--brand, #4f8cff);
  color: #fff;
  font-weight: 600;
}

@keyframes diag-overlay-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

@keyframes diag-sheet-in {
  from {
    opacity: 0;
    transform: translateY(20px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

.diag-fade-enter-active,
.diag-fade-leave-active {
  transition: opacity 150ms ease;
}

.diag-fade-enter-from,
.diag-fade-leave-to {
  opacity: 0;
}
</style>
