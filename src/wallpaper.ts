const MAX_SIDE = 2560;
const MAX_DATA_URL_LENGTH = 1_800_000;
const MAX_FILE_BYTES = 50 * 1024 * 1024;
const QUALITY_STEPS = [0.9, 0.82, 0.74, 0.66, 0.58, 0.5];
const SCALE_STEPS = 4;

export interface CompressImageOptions {
  /** 最长边像素上限；不传时沿用壁纸的 2560px */
  maxSide?: number;
  /** 压缩后 data URL 的最大长度；不传时沿用壁纸的 1.8M */
  maxDataUrlLength?: number;
}

let webpEncoding: boolean | undefined;

function supportsWebpEncoding(): boolean {
  if (webpEncoding !== undefined) return webpEncoding;
  try {
    const canvas = document.createElement('canvas');
    canvas.width = 1;
    canvas.height = 1;
    webpEncoding = canvas.toDataURL('image/webp').startsWith('data:image/webp');
  } catch {
    webpEncoding = false;
  }
  return webpEncoding;
}

function loadImage(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const image = new Image();
    image.decoding = 'async';
    image.onload = () => resolve(image);
    image.onerror = () => reject(new Error('无法读取这张图片，请换一张常见格式的图片'));
    image.src = src;
  });
}

/**
 * 把用户选的图片压缩成适合保存在本地的 data URL。
 * 优先使用 WebP（在相近体积下保留更多细节），不支持时退回 JPEG。
 * 只在本机处理，不会上传。
 */
export async function compressImageFile(
  file: File,
  options: CompressImageOptions = {},
): Promise<string> {
  const maxSide = options.maxSide ?? MAX_SIDE;
  const maxDataUrlLength = options.maxDataUrlLength ?? MAX_DATA_URL_LENGTH;
  if (file.type && !file.type.startsWith('image/')) {
    throw new Error('请选择图片文件');
  }
  if (file.size > MAX_FILE_BYTES) {
    throw new Error('图片太大，请换一张小于 50MB 的图片');
  }

  const objectUrl = URL.createObjectURL(file);
  try {
    const image = await loadImage(objectUrl);
    if (!image.naturalWidth || !image.naturalHeight) {
      throw new Error('图片尺寸无效');
    }

    const canvas = document.createElement('canvas');
    const context = canvas.getContext('2d');
    if (!context) throw new Error('当前设备无法处理图片');

    let scale = Math.min(1, maxSide / Math.max(image.naturalWidth, image.naturalHeight));
    const mime = supportsWebpEncoding() ? 'image/webp' : 'image/jpeg';
    for (let attempt = 0; attempt < SCALE_STEPS; attempt += 1) {
      canvas.width = Math.max(1, Math.round(image.naturalWidth * scale));
      canvas.height = Math.max(1, Math.round(image.naturalHeight * scale));
      context.imageSmoothingEnabled = true;
      context.imageSmoothingQuality = 'high';
      context.fillStyle = '#ffffff';
      context.fillRect(0, 0, canvas.width, canvas.height);
      context.drawImage(image, 0, 0, canvas.width, canvas.height);

      for (const quality of QUALITY_STEPS) {
        const dataUrl = canvas.toDataURL(mime, quality);
        if (dataUrl.length <= maxDataUrlLength) return dataUrl;
      }
      scale *= 0.72;
    }
    throw new Error('图片处理之后仍然太大，请换一张更小的图片');
  } finally {
    URL.revokeObjectURL(objectUrl);
  }
}
