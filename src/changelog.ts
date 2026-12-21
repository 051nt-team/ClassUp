/**
 * 应用内更新内容（单一来源）。
 *
 * - 升级后「发现新版本」弹窗：如果目标版本在这里有说明，优先显示本文件内容
 *   （GitHub Release 未填说明、Atom 兜底只有摘要时也不会空白）。
 * - 设置 →「应用与更新」→「本版更新内容」：显示当前版本对应条目。
 * - 发布新版本时同步更新本文件，并把同一份文字粘贴到 GitHub Release 正文
 *   （见 docs/RELEASE-1.5.1.md 的 Release 草稿）。
 */
export const CHANGELOG: Record<string, string> = {
  '1.5.1': `1.5.1 更新
• 课表文字滚动改为默认关闭：课表文字静止，课名最多两行；可在 设置 → 动效 中手动开启滚动
• 修复部分 vivo 桌面点击「添加桌面小组件」无反馈；增加预览图与返回桌面兜底`, 
  '1.5.0': `1.5.0 更新
• 权限设置里的耗电相关入口统一命名为「耗电行为控制」，与系统页名称一致
• 设置新增可收起的「动效」：拖课落位、今日面板/结束态、按压、当前时间线、空态与加载、课表文字滚动、成功反馈、触感震动，默认全部开启
• 课表文字支持滚动/静止切换；静止时课名最多显示两行（感谢贡献者 ruosha、HanafudaStore）
• 修复部分 vivo 桌面点击「添加桌面小组件」无反馈：请求前先反馈、不阻塞同步；补充预览图与返回桌面兜底，仍不支持时提示手动添加
• 新版本弹窗新增「忽略此版本」；分享给同学底部按钮自适应；关闭页面双指缩放
• 课前 30 分钟提醒优先使用精确调度（允许「精确闹钟」后更准时）；提醒仍为普通卡片/通知，不响闹钟铃声
• 设置新增「开机自启动」：开机后自动恢复后台胶囊/课前提醒服务，不打开 App 界面；默认开启
• 学习通只同步作业：移除考试检测、考试标签、考试提示与考试接口请求，旧缓存里的考试条目不再显示
• 创意工坊的「胶囊样式」命名与说明统一，不再使用其他称呼；自定义胶囊固定为圆角长条药丸，不会出现旧方形圆角样式
• 更新提示会展示更新内容；可随时在 设置 →「应用与更新」→「本版更新内容」查看
• 创意工坊：6 套整体风格、2 个内置桌面图标（不支持上传）、3 套胶囊样式、主题色/液态玻璃
• 默认桌面图标换成新蓝图标，备用工坊图标；可在创意工坊切换
• 全局「通知震动」：更新摘要、课程胶囊/悬浮提醒统一受控
• GitHub API 限流时使用 Releases Atom/原生检查兜底，不再只提示请求过于频繁`,
};

/** 取指定版本的本地更新内容；没有则返回空字符串（继续使用 GitHub Release 正文）。 */
export function changelogFor(version: string): string {
  const key = (version || '').trim().replace(/^v/i, '');
  return key ? CHANGELOG[key] ?? '' : '';
}

/** 「发现新版本」弹窗展示内容：本地已知版本优先，否则退回 GitHub Release 正文。 */
export function resolveUpdateNotes(version: string, body: string | null | undefined): string {
  return changelogFor(version) || (body || '').trim();
}

/** 当前应用版本的更新内容。 */
export function currentChangelog(version: string): string {
  return changelogFor(version);
}
