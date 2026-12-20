<script setup lang="ts">
/**
 * 首次启动「高精度刷新」询问弹层。
 *
 * 只在原生端第一次启动、且尚未开启高精度刷新时询问一次（由 App 读取
 * `classup.widget.precisionPrompted` 判定）；与启动流程串行：
 * 开屏 → 首次使用指导 → HUD 首次询问 → 本询问 → 更新弹窗。
 *
 * 弹层只负责展示与 emit，不调用原生插件：
 * - 「去设置开启」：关闭弹层并打开设置页，滚动到「桌面小组件」高精度入口（灰色闪动指引），
 *   由用户在设置里点「一键开启」；本弹层不保存开关、不自动打开任何系统设置；
 * - 「暂不开启」：记录已问，不改动任何设置（设置里仍保留「一键开启」入口）。
 */
defineProps<{
  open: boolean;
}>();

const emit = defineEmits<{
  (e: 'settings'): void;
  (e: 'skip'): void;
}>();
</script>

<template>
  <Teleport to="body">
    <Transition name="precision-prompt-fade">
      <div
        v-if="open"
        class="precision-prompt-overlay"
        role="dialog"
        aria-modal="true"
        aria-labelledby="precision-prompt-title"
        data-testid="precision-prompt"
      >
        <div class="precision-prompt-card">
          <div class="precision-prompt-visual" aria-hidden="true">
            <span class="precision-clock">08:00</span>
            <span class="precision-schedule">
              <i class="precision-dot" />
              <span>高精度 · 按课程边界刷新</span>
            </span>
            <span class="precision-prompt-caption">上课期间每分钟更新小组件进度</span>
          </div>

          <div class="precision-prompt-body">
            <span class="precision-prompt-kicker">桌面小组件 · 高精度刷新</span>
            <h2 id="precision-prompt-title" class="precision-prompt-title">开启高精度刷新？</h2>
            <p class="precision-prompt-text">
              默认低功耗可能延迟几分钟；开启后按课程边界刷新、上课每分钟更新，需允许「闹钟和提醒」，耗电略增。
            </p>
            <p class="precision-prompt-tip">请到 设置 →「桌面小组件」开启（需允许「闹钟和提醒」）。</p>
          </div>

          <footer class="precision-prompt-foot">
            <button
              type="button"
              class="precision-prompt-btn ghost"
              data-testid="precision-prompt-skip"
              @click="emit('skip')"
            >
              暂不开启
            </button>
            <button
              type="button"
              class="precision-prompt-btn primary"
              data-testid="precision-prompt-settings"
              data-legacy-testid="precision-prompt-enable"
              @click="emit('settings')"
            >
              去设置开启
            </button>
          </footer>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.precision-prompt-overlay {
  position: fixed;
  inset: 0;
  /* 与 HudPrompt 同层（两者不会同时出现），低于 Guide(60) / 开屏(80) / toast(100) */
  z-index: 59;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(16, 22, 36, 0.55);
  animation: precision-prompt-overlay-in 180ms ease-out;
}

.precision-prompt-card {
  display: flex;
  flex-direction: column;
  width: 100%;
  max-width: 400px;
  max-height: 88vh;
  overflow: hidden;
  border-radius: 22px;
  background: var(--surface, #ffffff);
  color: var(--text, #1f2430);
  box-shadow: 0 24px 60px rgba(10, 16, 30, 0.34);
  animation: precision-prompt-card-in 240ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.precision-prompt-visual {
  flex: none;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 24px 16px 18px;
  background: linear-gradient(160deg, #1f2937, #111827 65%, #0b1220);
}

.precision-clock {
  font-size: 30px;
  font-weight: 700;
  line-height: 1;
  letter-spacing: 0.02em;
  color: #f3f6ff;
  font-variant-numeric: tabular-nums;
}

.precision-schedule {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 8px 16px;
  border-radius: 999px;
  background: #05070c;
  color: #f3f6ff;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.02em;
  box-shadow: 0 0 0 1px rgba(255, 255, 255, 0.08), 0 8px 22px rgba(0, 0, 0, 0.45);
}

.precision-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #4f8cff;
  box-shadow: 0 0 10px rgba(79, 140, 255, 0.9);
}

.precision-prompt-caption {
  font-size: 10.5px;
  color: rgba(255, 255, 255, 0.5);
}

.precision-prompt-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 18px 6px;
  display: flex;
  flex-direction: column;
  gap: 7px;
}

.precision-prompt-kicker {
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--brand, #4f8cff);
}

.precision-prompt-title {
  margin: 0;
  font-size: 19px;
  font-weight: 700;
  line-height: 1.35;
}

.precision-prompt-text {
  margin: 0;
  font-size: 13.5px;
  line-height: 1.65;
  color: var(--text, #1f2430);
}

.precision-prompt-tip {
  margin: 8px 0 0;
  font-size: 12.5px;
  line-height: 1.55;
  color: var(--muted, #6b7280);
}

.precision-prompt-points {
  margin: 2px 0 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.precision-prompt-points li {
  position: relative;
  padding-left: 16px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--muted, #5c6472);
}

.precision-prompt-points li::before {
  content: '';
  position: absolute;
  left: 3px;
  top: 7px;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--brand, #4f8cff);
  opacity: 0.7;
}

.precision-prompt-error {
  margin: 2px 0 0;
  font-size: 12px;
  line-height: 1.55;
  color: #c0392b;
}

.precision-prompt-foot {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  padding: 12px 16px calc(14px + env(safe-area-inset-bottom, 0px));
  border-top: 1px solid var(--line, #e9ebf0);
}

.precision-prompt-btn {
  font: inherit;
  font-size: 12.5px;
  line-height: 1;
  padding: 10px 16px;
  border-radius: 999px;
  border: 1px solid var(--line, #e2e5ec);
  background: #fff;
  color: var(--text, #1f2430);
  cursor: pointer;
}

.precision-prompt-btn:disabled {
  opacity: 0.55;
}

.precision-prompt-btn.ghost {
  border-color: transparent;
  background: transparent;
  color: var(--muted, #7c8494);
}

.precision-prompt-btn.primary {
  border-color: transparent;
  background: var(--brand, #4f8cff);
  color: #fff;
  font-weight: 600;
}

@keyframes precision-prompt-overlay-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

@keyframes precision-prompt-card-in {
  from {
    opacity: 0;
    transform: translateY(16px) scale(0.98);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

.precision-prompt-fade-enter-active,
.precision-prompt-fade-leave-active {
  transition: opacity 160ms ease;
}

.precision-prompt-fade-enter-from,
.precision-prompt-fade-leave-to {
  opacity: 0;
}

@media (prefers-reduced-motion: reduce) {
  .precision-prompt-overlay,
  .precision-prompt-card {
    animation-duration: 0.01ms !important;
  }
}
</style>
