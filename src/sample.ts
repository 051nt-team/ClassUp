import type { Course } from './types';

export const DAYS = ['周一', '周二', '周三', '周四', '周五', '周六', '周日'];

/** 各节次开始时间，骨架版只展示开始时间 */
export const PERIODS = [
  '08:00',
  '08:55',
  '10:00',
  '10:55',
  '14:00',
  '14:55',
  '16:00',
  '16:55',
  '19:00',
  '19:55',
];

/** 各节次结束时间（与 PERIODS 一一对应，如学校作息不同可在这里调整） */
export const PERIOD_ENDS = [
  '08:45',
  '09:40',
  '10:45',
  '11:40',
  '14:45',
  '15:40',
  '16:45',
  '17:40',
  '19:45',
  '20:40',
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
