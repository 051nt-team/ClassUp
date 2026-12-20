<script setup lang="ts">
/**
 * 首次使用系统实时胶囊时的「实时更新」询问弹层。
 *
 * 触发条件（App 判定）：原生、系统支持实时胶囊、已启用系统胶囊、未允许「实时更新」、
 * 且未问过（localStorage `classup.liveUpdate.prompted`）。不满足条件时不弹、也不强行标记。
 *
 * 弹层只负责展示与 emit，不调用原生插件：
 * - 「去设置开启」：关闭弹层并打开设置页，滚动到「权限设置 → 实时更新」（灰色闪动指引），
 *   由用户在设置里点按钮去系统设置允许；本弹层不自动打开任何系统设置；
 * - 「暂不开启」：记录已问，不改动任何设置。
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
    <Transition name="realtime-prompt-fade">
      <div
        v-if="open"
        class="realtime-prompt-overlay"
        role="dialog"
        aria-modal="true"
        aria-labelledby="realtime-prompt-title"
        data-testid="realtime-prompt"
      >
        <div class="realtime-prompt-card">
          <div class="realtime-prompt-visual" aria-hidden="true">
            <span class="realtime-pill">
              <i class="realtime-dot" />
              <span>高等数学 · 剩 28 分</span>
            </span>
            <span class="realtime-prompt-caption">系统实时胶囊（流体云等）效果示意</span>
          </div>

          <div class="realtime-prompt-body">
            <span class="realtime-prompt-kicker">系统实时胶囊 · 实时更新</span>
            <h2 id="realtime-prompt-title" class="realtime-prompt-title">开启实时更新？</h2>
            <p class="realtime-prompt-text">
              系统实时胶囊（流体云等）需要允许 ClassUp 的「实时更新」；未允许时可能只显示普通通知。
            </p>
            <p class="realtime-prompt-tip">请在 设置 →「权限设置」→「实时更新」开启。</p>
            <p class="realtime-prompt-note">系统胶囊是否显示由系统与厂商决定。</p>
          </div>

          <footer class="realtime-prompt-foot">
            <button
              type="button"
              class="realtime-prompt-btn ghost"
              data-testid="realtime-prompt-skip"
              @click="emit('skip')"
            >
              暂不开启
            </button>
            <button
              type="button"
              class="realtime-prompt-btn primary"
              data-testid="realtime-prompt-settings"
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
.realtime-prompt-overlay {
  position: fixed;
  inset: 0;
  /* 与 PrecisionPrompt/HudPrompt 同层（不会同时出现），低于 Guide(60) / 开屏(80) / toast(100) */
  z-index: 59;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(16, 22, 36, 0.55);
  animation: realtime-prompt-overlay-in 180ms ease-out;
}

.realtime-prompt-card {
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
  animation: realtime-prompt-card-in 240ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.realtime-prompt-visual {
  flex: none;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 26px 16px 20px;
  background: linear-gradient(160deg, #1f2937, #111827 65%, #0b1220);
}

.realtime-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 10px 18px;
  border-radius: 999px;
  background: #05070c;
  color: #f3f6ff;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.02em;
  box-shadow: 0 0 0 1px rgba(255, 255, 255, 0.08), 0 8px 22px rgba(0, 0, 0, 0.45);
}

.realtime-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #cfd4dd;
  box-shadow: 0 0 10px rgba(207, 212, 221, 0.8);
}

.realtime-prompt-caption {
  font-size: 10.5px;
  color: rgba(255, 255, 255, 0.5);
}

.realtime-prompt-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 18px 6px;
  display: flex;
  flex-direction: column;
  gap: 7px;
}

.realtime-prompt-kicker {
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: #6b7280;
}

.realtime-prompt-title {
  margin: 0;
  font-size: 19px;
  font-weight: 700;
  line-height: 1.35;
}

.realtime-prompt-text {
  margin: 0;
  font-size: 13.5px;
  line-height: 1.65;
  color: var(--text, #1f2430);
}

.realtime-prompt-tip {
  margin: 6px 0 0;
  font-size: 12.5px;
  line-height: 1.55;
  color: var(--text, #1f2430);
}

.realtime-prompt-note {
  margin: 0;
  font-size: 11.5px;
  line-height: 1.55;
  color: var(--muted, #6b7280);
}

.realtime-prompt-foot {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  padding: 12px 16px calc(14px + env(safe-area-inset-bottom, 0px));
  border-top: 1px solid var(--line, #e9ebf0);
}

.realtime-prompt-btn {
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

.realtime-prompt-btn.ghost {
  border-color: transparent;
  background: transparent;
  color: var(--muted, #7c8494);
}

.realtime-prompt-btn.primary {
  border-color: transparent;
  background: #5b616d;
  color: #fff;
  font-weight: 600;
}

@keyframes realtime-prompt-overlay-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

@keyframes realtime-prompt-card-in {
  from {
    opacity: 0;
    transform: translateY(16px) scale(0.98);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

.realtime-prompt-fade-enter-active,
.realtime-prompt-fade-leave-active {
  transition: opacity 160ms ease;
}

.realtime-prompt-fade-enter-from,
.realtime-prompt-fade-leave-to {
  opacity: 0;
}

@media (prefers-reduced-motion: reduce) {
  .realtime-prompt-overlay,
  .realtime-prompt-card {
    animation-duration: 0.01ms !important;
  }
}
</style>
