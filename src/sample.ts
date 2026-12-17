import type { Course } from './types';

export const DAYS = ['周一', '周二', '周三', '周四', '周五', '周六', '周日'];

/**
 * 各节次开始时间：
 * - 上午 2 大节：1-2 节 08:00–09:45、3-4 节 10:15–12:00
 * - 下午 2 大节：5-6 节 14:30–16:15、7-8 节 16:35–18:20
 * - 晚间 1 大节：9-10 节 18:25–20:10（按 50 + 5 + 50 分钟拆为 9 节 18:25–19:15、10 节 19:20–20:10）
 * 改这里后，状态、课程时长进度、分组、自动当前周、小组件都会自动跟着更新。
 */
export const PERIODS = [
  '08:00',
  '08:55',
  '10:15',
  '11:10',
  '14:30',
  '15:25',
  '16:35',
  '17:30',
  '18:25',
  '19:20',
];

/** 各节次结束时间（与 PERIODS 一一对应；1–8 节按学校实际作息） */
export const PERIOD_ENDS = [
  '08:50',
  '09:45',
  '11:05',
  '12:00',
  '15:20',
  '16:15',
  '17:25',
  '18:20',
  '19:15',
  '20:10',
];

/** 示例数据，后续替换为本地存储 */
export const SAMPLE_COURSES: Course[] = [
  { id: '1', name: '高等数学', teacher: '张老师', room: '教1-201', color: '#4f8cff', day: 1, start: 1, end: 2 },
  { id: '2', name: '大学英语', teacher: '李老师', room: '教2-105', color: '#ff8a5b', day: 1, start: 5, end: 6 },
  { id: '3', name: '数据结构', teacher: '王老师', room: '计科楼301', color: '#43b581', day: 2, start: 3, end: 4 },
  { id: '4', name: '线性代数', teacher: '赵老师', room: '教1-203', color: '#b07cff', day: 3, start: 1, end: 2 },
  { id: '5', name: '数据结构实验', teacher: '王老师', room: '实验楼402', color: '#43b581', day: 3, start: 5, end: 6 },
  { id: '6', name: '大学英语', teacher: '李老师', room: '教2-105', color: '#ff8a5b', day: 4, start: 3, end: 4 },
  { id: '7', name: '马克思主义基本原理', teacher: '陈老师', room: '教3-101', color: '#ff6b81', day: 5, start: 1, end: 2 },
  { id: '8', name: '体育', teacher: '刘老师', room: '操场', color: '#2fb6c9', day: 5, start: 7, end: 8 },
];
