import type { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'com.classup.app',
  appName: 'ClassUp',
  webDir: 'dist',
  // 关闭 Capacitor 的调试日志，避免原生桥把 plugin options
  //（其中包含导入课表时的学号和密码）写入 logcat。
  loggingBehavior: 'none',
};

export default config;
