<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue';
import {
  findRoomLocation,
  normalizeRoomQuery,
  ROOM_BUILDING,
  ROOM_CAMPUS,
  ROOM_LOCATIONS,
  searchRoomLocations,
} from './room-locations';

const emit = defineEmits<{
  close: [];
}>();

const props = defineProps<{
  /** 从课程一键带入的教室编号，例如 FF203；为空时显示常规欢迎态 */
  initialQuery?: string;
}>();

const EXAMPLE_CODES = ['FF203', 'FZ208', 'FF410', 'FZ608'] as const;
const TOTAL_ROOMS = ROOM_LOCATIONS.length;
const LARGE_ROOMS = ROOM_LOCATIONS.filter((room) => room.kind === 'large').length;
const SMALL_ROOMS = TOTAL_ROOMS - LARGE_ROOMS;

const MAX_QUERY_LENGTH = 64;
const FOCUSABLE_SELECTOR = [
  'a[href]',
  'button:not([disabled])',
  'input:not([disabled])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  '[tabindex]:not([tabindex="-1"])',
].join(',');

function safeQuery(value: string | undefined) {
  return (value ?? '').trim().slice(0, MAX_QUERY_LENGTH);
}

const query = ref(safeQuery(props.initialQuery));
const inputEl = ref<HTMLInputElement | null>(null);
const panelEl = ref<HTMLElement | null>(null);
const activeIndex = ref(-1);
const composing = ref(false);

const normalized = computed(() => normalizeRoomQuery(query.value));
const exactMatch = computed(() => findRoomLocation(query.value));
const suggestions = computed(() =>
  normalized.value && !exactMatch.value ? searchRoomLocations(query.value, 6) : [],
);
const showSuggestions = computed(() => suggestions.value.length > 0);
const activeOptionId = computed(() => {
  const option = suggestions.value[activeIndex.value];
  return activeIndex.value >= 0 && option ? `room-option-${option.code}` : undefined;
});

watch(suggestions, () => {
  activeIndex.value = -1;
});

watch(
  () => props.initialQuery,
  (value) => {
    query.value = safeQuery(value);
  },
);

function focusInput() {
  void nextTick(() => {
    inputEl.value?.focus();
    inputEl.value?.select();
  });
}

function choose(code: string) {
  query.value = code;
  focusInput();
}

function clearQuery() {
  query.value = '';
  focusInput();
}

function focusableElements() {
  if (!panelEl.value) return [];
  return Array.from(panelEl.value.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR)).filter(
    (element) => element.getClientRects().length > 0 && element.getAttribute('aria-hidden') !== 'true',
  );
}

function onPanelKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    if (composing.value || event.isComposing || event.keyCode === 229) return;
    event.preventDefault();
    event.stopPropagation();
    emit('close');
    return;
  }
  if (event.key !== 'Tab') return;

  const items = focusableElements();
  if (!items.length) {
    event.preventDefault();
    panelEl.value?.focus();
    return;
  }

  const first = items[0];
  const last = items[items.length - 1];
  const active = document.activeElement;
  const inside = active instanceof HTMLElement && items.includes(active);

  if (event.shiftKey) {
    if (active === first || !inside) {
      event.preventDefault();
      last.focus();
    }
  } else if (active === last || !inside) {
    event.preventDefault();
    first.focus();
  }
}

function onInputKeydown(event: KeyboardEvent) {
  if (composing.value || event.isComposing || event.keyCode === 229) return;
  if (event.key === 'Escape') {
    event.preventDefault();
    event.stopPropagation();
    emit('close');
    return;
  }
  if (!showSuggestions.value) return;
  if (event.key === 'ArrowDown') {
    event.preventDefault();
    activeIndex.value = (activeIndex.value + 1) % suggestions.value.length;
  } else if (event.key === 'ArrowUp') {
    event.preventDefault();
    activeIndex.value =
      activeIndex.value <= 0 ? suggestions.value.length - 1 : activeIndex.value - 1;
  } else if (event.key === 'Enter') {
    event.preventDefault();
    const picked = suggestions.value[activeIndex.value] ?? suggestions.value[0];
    if (picked) choose(picked.code);
  }
}

function kindLabel(kind: 'large' | 'small') {
  return kind === 'large' ? '大教室 · FF' : '小教室 · FZ';
}

onMounted(() => {
  inputEl.value?.focus();
});
</script>

<template>
  <div
    class="room-overlay"
    role="presentation"
    @click.self="emit('close')"
  >
    <section
      ref="panelEl"
      class="room-panel"
      role="dialog"
      aria-modal="true"
      tabindex="-1"
      aria-labelledby="room-finder-title"
      aria-describedby="room-finder-desc"
      data-testid="room-finder"
      @keydown="onPanelKeydown"
    >
      <header class="room-head">
        <div>
          <p class="room-eyebrow">
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path d="M3 21h18M5 21V8l7-4 7 4v13M9 21v-5h6v5M9 10h.01M15 10h.01M12 10h.01M9 13h.01M15 13h.01" />
            </svg>
            {{ ROOM_BUILDING }}
          </p>
          <h2 id="room-finder-title">教室查询</h2>
        </div>
        <button type="button" class="room-close" aria-label="关闭教室查询" @click="emit('close')">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M6 6l12 12M18 6L6 18" />
          </svg>
        </button>
      </header>

      <p id="room-finder-desc" class="room-desc">
        输入教室编号，查看从哪个入口进、上几楼、往哪边走。
      </p>

      <div class="room-search" :class="{ 'has-value': query.length > 0 }">
        <svg class="room-search-icon" viewBox="0 0 24 24" aria-hidden="true">
          <circle cx="11" cy="11" r="7" />
          <path d="M20 20l-3.6-3.6" />
        </svg>
        <input
          ref="inputEl"
          v-model="query"
          type="text"
          inputmode="text"
          autocomplete="off"
          autocapitalize="characters"
          spellcheck="false"
          :maxlength="MAX_QUERY_LENGTH"
          placeholder="输入编号，如 FF203 / FZ208"
          aria-label="教室编号"
          role="combobox"
          aria-controls="room-suggestions"
          aria-autocomplete="list"
          :aria-expanded="showSuggestions"
          :aria-activedescendant="activeOptionId"
          @compositionstart="composing = true"
          @compositionend="composing = false"
          @keydown="onInputKeydown"
        />
        <button
          v-if="query.length > 0"
          type="button"
          class="room-clear"
          aria-label="清空输入"
          @click="clearQuery"
        >
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <circle cx="12" cy="12" r="9" />
            <path d="M9 9l6 6M15 9l-6 6" />
          </svg>
        </button>
      </div>

      <div class="room-body" aria-live="polite">
        <!-- 精确命中：直接给完整路线 -->
        <article v-if="exactMatch" :key="exactMatch.code" class="room-result" data-testid="room-result">
          <div class="room-result-head">
            <strong class="room-result-code">{{ exactMatch.code }}</strong>
            <span class="room-result-kind" :class="exactMatch.kind">{{ kindLabel(exactMatch.kind) }}</span>
          </div>
          <div class="room-route">
            <span class="room-route-label">
              <svg viewBox="0 0 24 24" aria-hidden="true">
                <path d="M12 21s7-6.1 7-12a7 7 0 10-14 0c0 5.9 7 12 7 12z" />
                <circle cx="12" cy="9" r="2.4" />
              </svg>
              路线
            </span>
            <p>{{ exactMatch.location }}</p>
          </div>
          <p class="room-result-meta">{{ ROOM_CAMPUS }} · {{ ROOM_BUILDING }}</p>
        </article>

        <!-- 正在输入：可点击或键盘选择的候选 -->
        <div
          v-else-if="showSuggestions"
          id="room-suggestions"
          class="room-suggestions"
          role="listbox"
          aria-label="候选教室"
        >
          <p class="room-list-label">选择教室</p>
          <button
            v-for="(room, index) in suggestions"
            :id="`room-option-${room.code}`"
            :key="room.code"
            type="button"
            role="option"
            class="room-suggestion"
            :class="{ active: activeIndex === index }"
            :aria-selected="activeIndex === index"
            @mouseenter="activeIndex = index"
            @click="choose(room.code)"
          >
            <span class="room-suggestion-code">{{ room.code }}</span>
            <span class="room-suggestion-kind">{{ room.kind === 'large' ? '大教室' : '小教室' }}</span>
            <span class="room-suggestion-route">{{ room.location }}</span>
          </button>
        </div>

        <!-- 首次打开：说明可查范围 -->
        <div v-else-if="!normalized" class="room-welcome">
          <div class="room-welcome-art" aria-hidden="true">
            <svg viewBox="0 0 64 64">
              <path class="art-building" d="M10 55h44M15 55V24l17-10 17 10v31M23 55V39h18v16" />
              <path class="art-dash" d="M24 29h3M37 29h3M24 35h3M37 35h3M30 55V43h4v12" />
              <circle class="art-pin" cx="45" cy="19" r="9" />
              <path class="art-pin-dot" d="M45 15v8M41 19h8" />
            </svg>
          </div>
          <strong>逸夫楼教室，一查就到</strong>
          <p>已收录 {{ TOTAL_ROOMS }} 间教室的位置，支持 FF 大教室与 FZ 小教室。</p>
        </div>

        <!-- 输入了内容但完全找不到 -->
        <div v-else class="room-no-result" role="status" data-testid="room-no-result">
          <span class="room-no-result-icon" aria-hidden="true">
            <svg viewBox="0 0 24 24">
              <circle cx="11" cy="11" r="7" />
              <path d="M20 20l-3.6-3.6M8.5 11h5" />
            </svg>
          </span>
          <strong>没有找到“{{ query.trim() }}”</strong>
          <p>请检查编号是否完整。目前只收录逸夫楼的教室，试试 FF203 或 FZ208。</p>
        </div>
      </div>

      <div v-if="!exactMatch" class="room-examples">
        <span>试试</span>
        <button v-for="code in EXAMPLE_CODES" :key="code" type="button" @click="choose(code)">
          {{ code }}
        </button>
      </div>

      <footer class="room-foot">
        <span><i class="dot large" aria-hidden="true" />FF 大教室 {{ LARGE_ROOMS }} 间</span>
        <span><i class="dot small" aria-hidden="true" />FZ 小教室 {{ SMALL_ROOMS }} 间</span>
      </footer>
    </section>
  </div>
</template>

<style scoped>
.room-overlay {
  position: fixed;
  inset: 0;
  z-index: 80;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: max(16px, env(safe-area-inset-top)) max(16px, env(safe-area-inset-right))
    max(16px, env(safe-area-inset-bottom)) max(16px, env(safe-area-inset-left));
  background: rgba(20, 25, 40, 0.45);
  animation: room-overlay-in 160ms ease-out;
}

.room-panel {
  width: 100%;
  max-width: 470px;
  max-height: min(88vh, 720px);
  display: flex;
  flex-direction: column;
  padding: 20px 20px 14px;
  overflow: hidden;
  color: var(--text, #1f2430);
  background: var(--surface, #fff);
  border: 1px solid rgba(255, 255, 255, 0.7);
  border-radius: 22px;
  box-shadow: 0 22px 60px rgba(20, 30, 60, 0.24);
  animation: room-panel-in 220ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.room-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.room-eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin: 0 0 4px;
  color: var(--brand, #4f8cff);
  font-size: 12px;
  font-weight: 650;
  letter-spacing: 0.04em;
}

.room-eyebrow svg {
  width: 14px;
  height: 14px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.room-head h2 {
  margin: 0;
  font-size: 22px;
  line-height: 1.25;
  letter-spacing: -0.01em;
}

.room-close {
  flex: none;
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  margin: -4px -4px 0 0;
  padding: 0;
  color: var(--muted, #8a90a0);
  background: transparent;
  border: 0;
  border-radius: 50%;
  cursor: pointer;
}

.room-close:hover {
  color: var(--text, #1f2430);
  background: var(--line, #e9ebf0);
}

.room-close svg,
.room-clear svg,
.room-search-icon,
.room-route-label svg,
.room-no-result-icon svg {
  fill: none;
  stroke: currentColor;
  stroke-width: 1.9;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.room-close svg {
  width: 19px;
  height: 19px;
}

.room-desc {
  margin: 8px 0 14px;
  color: var(--muted, #8a90a0);
  font-size: 13px;
  line-height: 1.55;
}

.room-search {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 12px;
  min-height: 48px;
  background: color-mix(in srgb, var(--bg, #f5f6f8) 72%, var(--surface, #fff));
  border: 1.5px solid var(--line, #e9ebf0);
  border-radius: 14px;
  transition:
    border-color 0.16s ease,
    box-shadow 0.16s ease,
    background-color 0.16s ease;
}

.room-search:focus-within {
  background: var(--surface, #fff);
  border-color: var(--brand, #4f8cff);
  box-shadow: 0 0 0 3px var(--brand-ring, rgba(79, 140, 255, 0.25));
}

.room-search-icon {
  flex: none;
  width: 19px;
  height: 19px;
  color: var(--muted, #8a90a0);
}

.room-search:focus-within .room-search-icon {
  color: var(--brand, #4f8cff);
}

.room-search input {
  flex: 1;
  min-width: 0;
  height: 44px;
  padding: 0;
  color: var(--text, #1f2430);
  font: inherit;
  font-size: 16px;
  font-weight: 550;
  letter-spacing: 0.025em;
  background: transparent;
  border: 0;
  outline: 0;
}

.room-search input::placeholder {
  color: var(--muted, #8a90a0);
  font-size: 14px;
  font-weight: 400;
  letter-spacing: 0;
  opacity: 0.86;
}

.room-clear {
  flex: none;
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  padding: 0;
  color: var(--muted, #8a90a0);
  background: transparent;
  border: 0;
  border-radius: 50%;
  cursor: pointer;
}

.room-clear:hover {
  color: var(--text, #1f2430);
  background: var(--line, #e9ebf0);
}

.room-clear svg {
  width: 18px;
  height: 18px;
}

.room-body {
  flex: 1 1 auto;
  min-height: 0;
  max-height: min(360px, 46vh);
  margin-top: 12px;
  overflow-y: auto;
  overscroll-behavior: contain;
}

.room-result {
  padding: 15px 16px 13px;
  background:
    radial-gradient(circle at 100% 0%, var(--brand-soft, rgba(79, 140, 255, 0.12)), transparent 52%),
    color-mix(in srgb, var(--brand-soft, rgba(79, 140, 255, 0.12)) 38%, var(--surface, #fff));
  border: 1px solid var(--brand-border, rgba(79, 140, 255, 0.28));
  border-radius: 16px;
  animation: room-result-in 200ms cubic-bezier(0.22, 0.61, 0.36, 1);
}

.room-result-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 12px;
}

.room-result-code {
  color: var(--text, #1f2430);
  font-size: 30px;
  font-weight: 760;
  line-height: 1;
  letter-spacing: 0.035em;
  font-variant-numeric: tabular-nums;
}

.room-result-kind {
  flex: none;
  padding: 4px 9px;
  font-size: 11px;
  font-weight: 650;
  line-height: 1.35;
  border-radius: 999px;
}

.room-result-kind.large {
  color: var(--brand, #4f8cff);
  background: var(--surface, #fff);
  border: 1px solid var(--brand-border, rgba(79, 140, 255, 0.28));
}

.room-result-kind.small {
  color: #16835a;
  background: #effaf4;
  border: 1px solid #c9eedc;
}

.room-route {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 11px 12px;
  background: var(--surface, #fff);
  border: 1px solid rgba(255, 255, 255, 0.9);
  border-radius: 12px;
}

.room-route-label {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding-top: 1px;
  color: var(--brand, #4f8cff);
  font-size: 12px;
  font-weight: 650;
}

.room-route-label svg {
  width: 15px;
  height: 15px;
}

.room-route p {
  margin: 0;
  color: var(--text, #1f2430);
  font-size: 14.5px;
  font-weight: 500;
  line-height: 1.65;
}

.room-result-meta {
  margin: 10px 2px 0;
  color: var(--muted, #8a90a0);
  font-size: 11.5px;
  line-height: 1.4;
}

.room-list-label {
  margin: 0 0 5px 4px;
  color: var(--muted, #8a90a0);
  font-size: 11.5px;
  font-weight: 600;
}

.room-suggestions {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.room-suggestion {
  display: grid;
  grid-template-columns: auto auto 1fr;
  align-items: center;
  column-gap: 8px;
  width: 100%;
  padding: 8px 9px;
  color: var(--text, #1f2430);
  text-align: left;
  background: transparent;
  border: 0;
  border-radius: 10px;
  cursor: pointer;
}

.room-suggestion:hover,
.room-suggestion.active {
  background: var(--brand-soft, rgba(79, 140, 255, 0.12));
}

.room-suggestion-code {
  color: var(--brand, #4f8cff);
  font-size: 14px;
  font-weight: 720;
  letter-spacing: 0.03em;
}

.room-suggestion-kind {
  padding: 1px 5px;
  color: var(--muted, #8a90a0);
  font-size: 10px;
  background: var(--surface, #fff);
  border: 1px solid var(--line, #e9ebf0);
  border-radius: 5px;
}

.room-suggestion-route {
  min-width: 0;
  overflow: hidden;
  color: var(--muted, #8a90a0);
  font-size: 11.5px;
  line-height: 1.5;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.room-welcome {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 10px 14px 5px;
  text-align: center;
}

.room-welcome-art {
  display: grid;
  place-items: center;
  width: 74px;
  height: 74px;
  margin-bottom: 8px;
  background: var(--brand-soft, rgba(79, 140, 255, 0.12));
  border-radius: 24px;
}

.room-welcome-art svg {
  width: 53px;
  height: 53px;
  fill: none;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.art-building {
  stroke: var(--brand, #4f8cff);
  stroke-width: 2.2;
}

.art-dash {
  stroke: var(--brand, #4f8cff);
  stroke-width: 2.4;
  opacity: 0.6;
}

.art-pin {
  fill: #ffb648;
  stroke: var(--surface, #fff);
  stroke-width: 2;
}

.art-pin-dot {
  stroke: var(--surface, #fff);
  stroke-width: 2;
}

.room-welcome strong {
  margin-bottom: 4px;
  font-size: 15px;
}

.room-welcome p {
  max-width: 300px;
  margin: 0;
  color: var(--muted, #8a90a0);
  font-size: 12.5px;
  line-height: 1.6;
}

.room-no-result {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 20px 16px 12px;
  text-align: center;
}

.room-no-result-icon {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  margin-bottom: 10px;
  color: var(--muted, #8a90a0);
  background: var(--bg, #f5f6f8);
  border-radius: 50%;
}

.room-no-result-icon svg {
  width: 22px;
  height: 22px;
}

.room-no-result strong {
  max-width: 100%;
  overflow-wrap: anywhere;
  font-size: 14.5px;
}

.room-no-result p {
  max-width: 320px;
  margin: 6px 0 0;
  color: var(--muted, #8a90a0);
  font-size: 12.5px;
  line-height: 1.6;
}

.room-examples {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-top: 10px;
  color: var(--muted, #8a90a0);
  font-size: 12px;
}

.room-examples button {
  padding: 4px 9px;
  color: var(--text, #1f2430);
  font: inherit;
  font-weight: 600;
  letter-spacing: 0.025em;
  background: var(--bg, #f5f6f8);
  border: 1px solid var(--line, #e9ebf0);
  border-radius: 8px;
  cursor: pointer;
}

.room-examples button:hover {
  color: var(--brand, #4f8cff);
  background: var(--brand-soft, rgba(79, 140, 255, 0.12));
  border-color: var(--brand-border, rgba(79, 140, 255, 0.28));
}

.room-foot {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 16px;
  margin-top: 10px;
  padding-top: 11px;
  color: var(--muted, #8a90a0);
  font-size: 11.5px;
  border-top: 1px solid var(--line, #e9ebf0);
}

.room-foot span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.dot {
  display: inline-block;
  width: 7px;
  height: 7px;
  border-radius: 50%;
}

.dot.large {
  background: var(--brand, #4f8cff);
}

.dot.small {
  background: #25a36f;
}

@keyframes room-overlay-in {
  from {
    opacity: 0;
  }
}

@keyframes room-panel-in {
  from {
    opacity: 0;
    transform: translateY(12px) scale(0.975);
  }
}

@keyframes room-result-in {
  from {
    opacity: 0;
    transform: translateY(4px);
  }
}

@media (max-width: 420px) {
  .room-panel {
    padding: 18px 16px 12px;
    border-radius: 20px;
  }

  .room-head h2 {
    font-size: 20px;
  }

  .room-result-code {
    font-size: 27px;
  }

  .room-route {
    gap: 7px;
    padding: 10px;
  }

  .room-suggestion-route {
    font-size: 11px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .room-overlay,
  .room-panel,
  .room-result {
    animation: none;
  }
}
</style>
