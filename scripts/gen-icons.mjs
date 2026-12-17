// 由 src/assets/logo.svg 生成 Android 启动图标与启动图
import { Resvg } from '@resvg/resvg-js';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const resDir = join(root, 'android/app/src/main/res');
const logo = readFileSync(join(root, 'src/assets/logo.svg'), 'utf8');

const DENSITIES = { mdpi: 1, hdpi: 1.5, xhdpi: 2, xxhdpi: 3, xxxhdpi: 4 };

function renderLogo(size) {
  return new Resvg(logo, { fitTo: { mode: 'width', value: size } }).render().asPng();
}

// 传统图标按 48dp，自适应图标前景按 108dp
const ICONS = { ic_launcher: 48, ic_launcher_round: 48, ic_launcher_foreground: 108 };

for (const [name, base] of Object.entries(ICONS)) {
  for (const [density, scale] of Object.entries(DENSITIES)) {
    const file = join(resDir, `mipmap-${density}`, `${name}.png`);
    if (!existsSync(dirname(file))) continue;
    writeFileSync(file, renderLogo(Math.round(base * scale)));
  }
}

/** 把 logo 居中放到白色启动图上 */
function renderSplash(width, height) {
  const inner = logo
    .replace(/^[\s\S]*?<svg[^>]*>/, '')
    .replace(/<\/svg>\s*$/, '');
  const size = Math.min(width, height) * 0.34;
  const scale = size / 1024;
  const x = (width - size) / 2;
  const y = (height - size) / 2;
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink"` +
    ` width="${width}" height="${height}" viewBox="0 0 ${width} ${height}">` +
    `<rect width="${width}" height="${height}" fill="#ffffff"/>` +
    `<g transform="translate(${x} ${y}) scale(${scale})">${inner}</g></svg>`;
  return new Resvg(svg).render().asPng();
}

function pngSize(buf) {
  return { width: buf.readUInt32BE(16), height: buf.readUInt32BE(20) };
}

const splashDirs = [
  'drawable',
  ...Object.keys(DENSITIES).map((d) => `drawable-port-${d}`),
  ...Object.keys(DENSITIES).map((d) => `drawable-land-${d}`),
];

for (const dir of splashDirs) {
  const file = join(resDir, dir, 'splash.png');
  if (!existsSync(file)) continue;
  const { width, height } = pngSize(readFileSync(file));
  writeFileSync(file, renderSplash(width, height));
}

console.log('已从 src/assets/logo.svg 生成 Android 图标与启动图');
