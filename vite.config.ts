import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';

export default defineConfig({
  plugins: [vue()],
  // Capacitor 打包后从本地静态资源加载，相对路径最稳
  base: './',
});
