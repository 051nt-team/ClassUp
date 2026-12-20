<script setup lang="ts">
/**
 * 首次使用「实时胶囊 / 悬浮提醒」询问弹层。
 *
 * 只在第一次（原生记录 prompted=false）由 App 弹出一次：
 * - 「开启系统胶囊」：走 Android 16+ Live Updates / 厂商流体云等系统实时胶囊通道；
 * - 「自定义悬浮胶囊」：兼容旧系统/不支持系统胶囊的机型（需要悬浮窗权限）；
 * - 「暂不启用」：只记录已询问，之后不再主动弹；用户仍可在「设置」里手动开启或切换。
 *
 * 弹层本身不调用原生插件，具体授权/保存逻辑由父组件统一处理（失败要能回滚/提示）。
 */
withDefaults(
  defineProps<{
    open: boolean;
    busy?: boolean;
    /** 开启失败时的提示（例如系统设置页打不开） */
    error?: string;
    /** 当前系统是否支持系统实时胶囊（Android 16+ / 厂商适配）；不支持时提供自定义悬浮胶囊作为替代 */
    systemSupported?: boolean;
    /** 归一后的厂商（oneplus 时提醒打开流体云权限） */
    oem?: string;
  }>(),
  { busy: false, error: '', systemSupported: true, oem: '' },
);

const emit = defineEmits<{
  (e: 'update:open', value: boolean): void;
  (e: 'enable', mode: 'system' | 'custom'): void;
  (e: 'skip'): void;
}>();
</script>

<template>
  <Teleport to="body">
    <Transition name="hud-prompt-fade">
      <div
        v-if="open"
        class="hud-prompt-overlay"
        role="dialog"
        aria-modal="true"
        aria-labelledby="hud-prompt-title"
      >
        <div class="hud-prompt-card">
          <div class="hud-prompt-visual" aria-hidden="true">
            <span class="hud-island-demo">
              <i class="hud-island-dot" />
              <span>高等数学 · 剩 28 分</span>
            </span>
            <span class="hud-prompt-caption">系统胶囊效果示意（由系统与厂商决定）</span>
          </div>

          <div class="hud-prompt-body">
            <span class="hud-prompt-kicker">实时胶囊 · 悬浮提醒</span>
            <h2 id="hud-prompt-title" class="hud-prompt-title">启用实时胶囊？</h2>
            <p class="hud-prompt-text">
              <template v-if="systemSupported">
                上课期间和课前 30 分钟显示当前/下一节课与剩余时间；系统胶囊样式由系统与厂商决定，
                可在「设置」中调整。
              </template>
              <template v-else>
                当前系统不支持系统胶囊（需 Android 16+ 或厂商适配）；可用自定义悬浮替代，
                在上课期间和课前 30 分钟显示在屏幕顶部。
              </template>
            </p>
            <ul class="hud-prompt-points">
              <li v-if="systemSupported">系统胶囊需要通知权限，并允许「实时更新」。</li>
              <li>自定义悬浮需要「显示在其他应用的上层」权限。</li>
              <li>可随时在「设置」里切换或关闭。</li>
            </ul>
            <p v-if="oem === 'oneplus'" class="hud-prompt-oneplus">
              一加用户：请到系统设置 → 通知与状态栏 → 流体云（实时活动），为 ClassUp 打开流体云权限。
            </p>
            <p v-if="error" class="hud-prompt-error">{{ error }}</p>
          </div>

          <footer class="hud-prompt-foot">
            <button type="button" class="hud-prompt-btn ghost" :disabled="busy" @click="emit('skip')">
              暂不启用
            </button>
            <button
              type="button"
              class="hud-prompt-btn"
              :class="{ primary: !systemSupported }"
              :disabled="busy"
              @click="emit('enable', 'custom')"
            >
              {{ !systemSupported && busy ? '正在开启…' : '自定义悬浮胶囊' }}
            </button>
            <button
              v-if="systemSupported"
              type="button"
              class="hud-prompt-btn primary"
              :disabled="busy"
              @click="emit('enable', 'system')"
            >
              开启系统胶囊
            </button>
          </footer>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.hud-prompt-overlay {
  position: fixed;
  inset: 0;
  z-index: 58;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(16, 22, 36, 0.55);
  animation: hud-prompt-overlay-in 180ms ease-out;
}

.hud-prompt-card {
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
  animation: hud-prompt-card-in 240ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.hud-prompt-visual {
  flex: none;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 26px 16px 20px;
  background: linear-gradient(160deg, #1f2937, #111827 65%, #0b1220);
}

.hud-island-demo {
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

.hud-island-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #4f8cff;
  box-shadow: 0 0 10px rgba(79, 140, 255, 0.9);
}

.hud-prompt-caption {
  font-size: 10.5px;
  color: rgba(255, 255, 255, 0.5);
}

.hud-prompt-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 18px 6px;
  display: flex;
  flex-direction: column;
  gap: 7px;
}

.hud-prompt-kicker {
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--brand, #4f8cff);
}

.hud-prompt-title {
  margin: 0;
  font-size: 19px;
  font-weight: 700;
  line-height: 1.35;
}

.hud-prompt-text {
  margin: 0;
  font-size: 13.5px;
  line-height: 1.65;
  color: var(--text, #1f2430);
}

.hud-prompt-points {
  margin: 2px 0 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.hud-prompt-points li {
  position: relative;
  padding-left: 16px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--muted, #5c6472);
}

.hud-prompt-points li::before {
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

.hud-prompt-error {
  margin: 2px 0 0;
  font-size: 12px;
  line-height: 1.55;
  color: #c0392b;
}

.hud-prompt-oneplus {
  margin: 2px 0 0;
  padding: 7px 9px;
  border-radius: 8px;
  background: rgba(79, 140, 255, 0.1);
  color: #2f5fb8;
  font-size: 12px;
  line-height: 1.55;
}

.hud-prompt-foot {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 8px;
  padding: 12px 16px calc(14px + env(safe-area-inset-bottom, 0px));
  border-top: 1px solid var(--line, #e9ebf0);
}

.hud-prompt-btn {
  font: inherit;
  font-size: 12.5px;
  line-height: 1;
  padding: 10px 14px;
  border-radius: 999px;
  border: 1px solid var(--line, #e2e5ec);
  background: #fff;
  color: var(--text, #1f2430);
  cursor: pointer;
}

.hud-prompt-btn:disabled {
  opacity: 0.55;
}

.hud-prompt-btn.ghost {
  border-color: transparent;
  background: transparent;
  color: var(--muted, #7c8494);
}

.hud-prompt-btn.primary {
  border-color: transparent;
  background: var(--brand, #4f8cff);
  color: #fff;
  font-weight: 600;
}

@keyframes hud-prompt-overlay-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

@keyframes hud-prompt-card-in {
  from {
    opacity: 0;
    transform: translateY(16px) scale(0.98);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

.hud-prompt-fade-enter-active,
.hud-prompt-fade-leave-active {
  transition: opacity 160ms ease;
}

.hud-prompt-fade-enter-from,
.hud-prompt-fade-leave-to {
  opacity: 0;
}

@media (prefers-reduced-motion: reduce) {
  .hud-prompt-overlay,
  .hud-prompt-card {
    animation-duration: 0.01ms !important;
  }
}
</style>
