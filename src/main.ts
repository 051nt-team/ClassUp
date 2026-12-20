import { createApp } from 'vue';
import App from './App.vue';
import './styles.css';

createApp(App).mount('#app');

// 时间提醒功能已移除：清理旧版本留下的本地提醒列表与排程版本号。
try {
  localStorage.removeItem('classup.reminders.v1');
  localStorage.removeItem('classup.reminders.scheduleVersion');
} catch {
  // ignore
}

// 关闭前端双指缩放（Android WebView 的 viewport 可能不生效，这里再做一层兜底）；
// 不影响单指拖动、长按拖课和页面原生纵向滚动。
document.addEventListener('gesturestart', (event) => event.preventDefault(), { passive: false });
document.addEventListener(
  'touchmove',
  (event) => {
    if (event.touches.length > 1) event.preventDefault();
  },
  { passive: false },
);
