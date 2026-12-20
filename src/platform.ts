import { Capacitor } from '@capacitor/core';

export function isAndroidPlatform(): boolean {
  return Capacitor.getPlatform() === 'android';
}
