// 由 src/assets/logo.svg 生成启动图；由 assets/icon-primary.png / icon-workshop.png 生成 Android 桌面图标。
// 主图标：assets/icon-primary.png；创意工坊备用图标：assets/icon-workshop.png（用户不能自行上传）。
import { Resvg } from '@resvg/resvg-js';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const resDir = join(root, 'android/app/src/main/res');
const logo = readFileSync(join(root, 'src/assets/logo.svg'), 'utf8');
const primaryIcon = readFileSync(join(root, 'assets/icon-primary.png'));
const workshopIcon = readFileSync(join(root, 'assets/icon-workshop.png'));

const DENSITIES = { mdpi: 1, hdpi: 1.5, xhdpi: 2, xxhdpi: 3, xxxhdpi: 4 };

function renderLogo(size) {
  return new Resvg(logo, { fitTo: { mode: 'width', value: size } }).render().asPng();
}

/**
 * 把位图铺到正方形画布。
 * - round=true：圆形裁切（旧版圆形图标）
 * - innerScale<1：居中缩小（自适应图标前景留安全区）
 */
function renderBitmap(png, size, { round = false, innerScale = 1 } = {}) {
  const href = `data:image/png;base64,${png.toString('base64')}`;
  const inner = size * innerScale;
  const offset = (size - inner) / 2;
  const clip = round
    ? `<defs><clipPath id="round"><circle cx="${size / 2}" cy="${size / 2}" r="${size / 2}"/></clipPath></defs>`
    : '';
  const image = `<image x="${offset}" y="${offset}" width="${inner}" height="${inner}" href="${href}" preserveAspectRatio="xMidYMid meet"/>`;
  const body = round ? `<g clip-path="url(#round)">${image}</g>` : image;
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}" viewBox="0 0 ${size} ${size}">` +
    `${clip}${body}</svg>`;
  return new Resvg(svg).render().asPng();
}

// 自适应图标：108dp 画布；主图缩到 78dp 居中，保证在 66dp 安全区内容不被系统圆形/圆角遮罩裁切。
const SAFE_FOREGROUND_SCALE = 78 / 108;
const ICON_SETS = [
  { name: 'ic_launcher', source: primaryIcon },
  { name: 'ic_launcher_workshop', source: workshopIcon },
];

for (const { name, source } of ICON_SETS) {
  for (const [density, scale] of Object.entries(DENSITIES)) {
    const dir = join(resDir, `mipmap-${density}`);
    if (!existsSync(dir)) continue;
    writeFileSync(join(dir, `${name}.png`), renderBitmap(source, Math.round(48 * scale)));
    writeFileSync(
      join(dir, `${name}_round.png`),
      renderBitmap(source, Math.round(48 * scale), { round: true }),
    );
    writeFileSync(
      join(dir, `${name}_foreground.png`),
      renderBitmap(source, Math.round(108 * scale), { innerScale: SAFE_FOREGROUND_SCALE }),
    );
  }
}

// 创意工坊预览图（256px，避免把 600KB 原图打进前端包）
const previewDir = join(root, 'src/assets/workshop');
for (const [file, source] of [
  ['icon-default.png', primaryIcon],
  ['icon-workshop.png', workshopIcon],
]) {
  writeFileSync(join(previewDir, file), renderBitmap(source, 256));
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

console.log('已生成 launcher 图标（主/创意工坊）与启动图');
