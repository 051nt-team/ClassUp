const MAX_SIDE = 1600;
const MAX_DATA_URL_LENGTH = 1_500_000;
const MAX_FILE_BYTES = 50 * 1024 * 1024;
const QUALITY_STEPS = [0.82, 0.72, 0.62, 0.52, 0.42];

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
 * 把用户选的图片压缩成适合保存在本地的 JPEG data URL。
 * 只在本机处理，不会上传。
 */
export async function compressImageFile(file: File): Promise<string> {
  if (!file.type.startsWith('image/')) {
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

    let scale = Math.min(1, MAX_SIDE / Math.max(image.naturalWidth, image.naturalHeight));
    for (let attempt = 0; attempt < 3; attempt += 1) {
      canvas.width = Math.max(1, Math.round(image.naturalWidth * scale));
      canvas.height = Math.max(1, Math.round(image.naturalHeight * scale));
      context.fillStyle = '#ffffff';
      context.fillRect(0, 0, canvas.width, canvas.height);
      context.drawImage(image, 0, 0, canvas.width, canvas.height);

      for (const quality of QUALITY_STEPS) {
        const dataUrl = canvas.toDataURL('image/jpeg', quality);
        if (dataUrl.length <= MAX_DATA_URL_LENGTH) return dataUrl;
      }
      scale *= 0.7;
    }
    throw new Error('图片处理之后仍然太大，请换一张更小的图片');
  } finally {
    URL.revokeObjectURL(objectUrl);
  }
}
