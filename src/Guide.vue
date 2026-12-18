<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { GUIDE_STEPS, markGuideSeen } from './guide';
import type { GuideStep } from './guide';

/**
 * 基础使用指导（步骤向导）。
 *
 * 用法：
 *   <Guide v-model:open="showGuide" />
 * 或
 *   <Guide :open="showGuide" @close="showGuide = false" />
 *
 * 组件自包含样式、Teleport 到 body，父组件只维护开关。
 * 关闭时（跳过/完成/点遮罩）都会记录已读，避免下次启动再自动弹出；
 * 从「设置 → 回放使用指导」打开时只是重新播放，不影响已读标记。
 */
const props = withDefaults(
  defineProps<{
    open: boolean;
    /** 步骤列表，默认使用内置 GUIDE_STEPS */
    steps?: GuideStep[];
    /** 标题栏右侧小标签，默认「使用指导」 */
    kicker?: string;
  }>(),
  { kicker: '使用指导' },
);

const emit = defineEmits<{
  (e: 'update:open', value: boolean): void;
  (e: 'close'): void;
  (e: 'done'): void;
}>();

const list = computed<GuideStep[]>(() =>
  props.steps && props.steps.length ? props.steps : GUIDE_STEPS,
);
const index = ref(0);
const step = computed<GuideStep>(() => list.value[Math.min(index.value, list.value.length - 1)]);
const isLast = computed(() => index.value >= list.value.length - 1);
const progress = computed(() =>
  list.value.length > 1 ? (index.value / (list.value.length - 1)) * 100 : 100,
);

watch(
  () => props.open,
  (open) => {
    if (open) index.value = 0;
  },
);

function finish(): void {
  markGuideSeen();
  emit('done');
  emit('update:open', false);
  emit('close');
}

function next(): void {
  if (isLast.value) {
    finish();
    return;
  }
  index.value += 1;
}

function prev(): void {
  if (index.value === 0) return;
  index.value -= 1;
}

function skip(): void {
  finish();
}
</script>

<template>
  <Teleport to="body">
    <Transition name="guide-fade">
      <div
        v-if="open"
        class="guide-overlay"
        role="dialog"
        aria-modal="true"
        aria-labelledby="guide-title"
        @click.self="skip"
      >
        <div class="guide-card">
          <header class="guide-head">
            <span class="guide-kicker">{{ kicker }}</span>
            <button type="button" class="guide-close" aria-label="关闭使用指导" @click="skip">
              ×
            </button>
          </header>

          <div class="guide-progress" aria-hidden="true">
            <span class="guide-progress-fill" :style="{ width: progress + '%' }" />
          </div>

          <div class="guide-body">
            <div class="guide-step-index">
              第 {{ index + 1 }} / {{ list.length }} 步
            </div>
            <h2 id="guide-title" class="guide-title">{{ step.title }}</h2>
            <p class="guide-text">{{ step.body }}</p>
            <ul v-if="step.points?.length" class="guide-points">
              <li v-for="(point, i) in step.points" :key="i">{{ point }}</li>
            </ul>
          </div>

          <div class="guide-dots" role="tablist" aria-label="引导步骤">
            <button
              v-for="(item, i) in list"
              :key="item.id"
              type="button"
              class="guide-dot"
              :class="{ active: i === index, done: i < index }"
              role="tab"
              :aria-selected="i === index"
              :aria-label="`第 ${i + 1} 步：${item.title}`"
              @click="index = i"
            />
          </div>

          <footer class="guide-foot">
            <button type="button" class="guide-btn ghost" @click="skip">跳过</button>
            <span class="guide-spacer" />
            <button
              v-if="index > 0"
              type="button"
              class="guide-btn"
              @click="prev"
            >
              上一步
            </button>
            <button type="button" class="guide-btn primary" @click="next">
              {{ isLast ? '开始使用' : '下一步' }}
            </button>
          </footer>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.guide-overlay {
  position: fixed;
  inset: 0;
  z-index: 60;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(16, 22, 36, 0.55);
  animation: guide-overlay-in 180ms ease-out;
}

.guide-card {
  display: flex;
  flex-direction: column;
  width: 100%;
  max-width: 420px;
  max-height: 86vh;
  overflow: hidden;
  border-radius: 20px;
  background: var(--surface, #ffffff);
  color: var(--text, #1f2430);
  box-shadow: 0 24px 60px rgba(10, 16, 30, 0.32);
  animation: guide-card-in 240ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.guide-head {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 12px 14px 8px 18px;
}

.guide-kicker {
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.08em;
  text-transform: uppercase;
  color: var(--brand, #4f8cff);
}

.guide-close {
  width: 30px;
  height: 30px;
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

.guide-close:active {
  background: rgba(15, 23, 42, 0.06);
}

.guide-progress {
  flex: none;
  height: 3px;
  margin: 0 18px;
  border-radius: 3px;
  background: rgba(15, 23, 42, 0.08);
  overflow: hidden;
}

.guide-progress-fill {
  display: block;
  height: 100%;
  border-radius: 3px;
  background: var(--brand, #4f8cff);
  transition: width 260ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.guide-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 18px 8px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  -webkit-overflow-scrolling: touch;
}

.guide-step-index {
  font-size: 11px;
  color: var(--muted, #7c8494);
}

.guide-title {
  margin: 0;
  font-size: 19px;
  line-height: 1.35;
  font-weight: 700;
}

.guide-text {
  margin: 0;
  font-size: 14px;
  line-height: 1.65;
  color: var(--text, #1f2430);
}

.guide-points {
  margin: 4px 0 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.guide-points li {
  position: relative;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--muted, #5c6472);
}

.guide-points li::before {
  content: '';
  position: absolute;
  left: 4px;
  top: 8px;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand, #4f8cff);
  opacity: 0.7;
}

.guide-dots {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 8px 18px 4px;
  flex-wrap: wrap;
}

.guide-dot {
  width: 7px;
  height: 7px;
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: rgba(15, 23, 42, 0.16);
  cursor: pointer;
  transition: transform 160ms ease, background 160ms ease;
}

.guide-dot.done {
  background: var(--brand-border, rgba(79, 140, 255, 0.5));
}

.guide-dot.active {
  background: var(--brand, #4f8cff);
  transform: scale(1.35);
}

.guide-foot {
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px 14px calc(14px + env(safe-area-inset-bottom, 0px));
  border-top: 1px solid var(--line, #e9ebf0);
}

.guide-spacer {
  flex: 1;
}

.guide-btn {
  font: inherit;
  font-size: 13px;
  line-height: 1;
  padding: 10px 16px;
  border-radius: 999px;
  border: 1px solid var(--line, #e2e5ec);
  background: #fff;
  color: var(--text, #1f2430);
  cursor: pointer;
}

.guide-btn:active {
  opacity: 0.72;
}

.guide-btn.ghost {
  border-color: transparent;
  background: transparent;
  color: var(--muted, #7c8494);
}

.guide-btn.primary {
  border-color: transparent;
  background: var(--brand, #4f8cff);
  color: #fff;
  font-weight: 600;
}

@keyframes guide-overlay-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

@keyframes guide-card-in {
  from {
    opacity: 0;
    transform: translateY(16px) scale(0.98);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

.guide-fade-enter-active,
.guide-fade-leave-active {
  transition: opacity 160ms ease;
}

.guide-fade-enter-from,
.guide-fade-leave-to {
  opacity: 0;
}

@media (prefers-reduced-motion: reduce) {
  .guide-overlay,
  .guide-card,
  .guide-progress-fill {
    animation-duration: 0.01ms !important;
    transition-duration: 0.01ms !important;
  }
}
</style>
