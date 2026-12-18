export type SplashStyle = 'poster' | 'card' | 'minimal';

export const DEFAULT_SPLASH_STYLE: SplashStyle = 'poster';
export const DEFAULT_SPLASH_ENABLED = false;

/** 自动进入主页前展示开屏页的时长；点击开屏页可提前跳过。 */
export const SPLASH_DURATION_MS = 2000;

/** 开屏图片只在本机压缩保存，限制比壁纸更严格，避免和壁纸一起占满 localStorage。 */
export const MAX_SPLASH_IMAGE_SIDE = 1600;
export const MAX_SPLASH_IMAGE_LENGTH = 1_200_000;

export interface SplashStyleOption {
  value: SplashStyle;
  label: string;
  hint: string;
}

export const SPLASH_STYLES: readonly SplashStyleOption[] = [
  {
    value: 'poster',
    label: '全屏海报',
    hint: '图片铺满全屏，底部显示 ClassUp 标志和标语；没有图片时使用主题色渐变。',
  },
  {
    value: 'card',
    label: '居中卡片',
    hint: '图片放进画面中央的卡片，背景自动模糊；没有图片时使用主题色渐变。',
  },
  {
    value: 'minimal',
    label: '极简标志',
    hint: '只展示主题色渐变、ClassUp 标志和标语，不使用自定义图片。',
  },
];

export function isSplashStyle(value: unknown): value is SplashStyle {
  return value === 'poster' || value === 'card' || value === 'minimal';
}

export function splashStyleOption(style: SplashStyle): SplashStyleOption {
  return (
    SPLASH_STYLES.find((option) => option.value === style) ??
    SPLASH_STYLES[0]
  );
}
