package com.classup.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.SSLException;

/**
 * 学习通（超星）只读同步原生插件。
 *
 * <p><b>方法：</b>
 * <ul>
 *   <li>{@code status()} → {{@code loggedIn}, {@code savedAt}}</li>
 *   <li>{@code login()} → 打开内置 WebView 手动登录；返回 {@code loggedIn}/{@code cancelled}/{@code savedAt}</li>
 *   <li>{@code logout()} → 清 Cookie 与加密会话；返回 {@code loggedIn:false}</li>
 *   <li>{@code fetchTasks({maxCourses?, includeExams?})} → 只读抓取作业/考试：
 *       {{@code homeworks}, {@code exams}, {@code syncedAt}, {@code warnings}, {@code courses}}</li>
 *   <li>{@code openTask({url, title?})} → 带登录态的内置 WebView 打开任务原页只读查看</li>
 * </ul>
 *
 * <p><b>只读保证：</b>HTTP 层只允许 GET 与一个固定 POST（课程列表
 * {@code /visit/courselistdata}）；不调用任何答题/提交/签到/刷课/考试开始接口，不自动打开
 * 考试作答，不注入 JS。工作线程内顺序请求并限制课程数/频率；不把 Cookie 输出到日志或异常。</p>
 *
 * <p><b>频率与规模限制：</b>进程内同一时间只允许一个同步（{@code BUSY}）；两次同步开始
 * 间隔至少 {@link #MIN_SYNC_INTERVAL_MS}（{@code RATE_LIMITED}）；课程数默认 20、硬上限 30；
 * 每个请求之间停顿 {@link #REQUEST_GAP_MS}；单请求超时 15s/20s、最多 5 次重定向、响应体
 * 3MB 截断，避免拖垮学习通或本机内存。</p>
 *
 * <p><b>未用真实账号验证：</b>所有端点和 HTML 结构来自公开资料与合成 mock；课程列表
 * 主路径（POST mooc1-1）与考试页候选（exam-list）未经线上验证，代码已有回退与 warnings。
 * 考试接口无法可靠确认时不会让整个同步失败，详见 {@code .research/learning/NOTES.md}。</p>
 */
@CapacitorPlugin(name = "Chaoxing")
public class ChaoxingPlugin extends Plugin {

    private static final String BASE_URL = "https://i.chaoxing.com/base";
    private static final String COURSELIST_PRIMARY = "https://mooc1-1.chaoxing.com/mooc-ans/visit/courselistdata";
    private static final String COURSELIST_FALLBACK = "https://mooc1.chaoxing.com/mooc-ans/visit/courselistdata";
    private static final String COURSELIST_MOOC2 = "https://mooc2-ans.chaoxing.com/mooc2-ans/visit/courselistdata";
    private static final String COURSELIST_FORM =
            "courseType=1&courseFolderId=0&baseEducation=0&superstarClass=&courseFolderSize=0";
    private static final String WORK_LIST_PATH = "/mooc2/work/list";
    private static final String EXAM_LIST_PATH_PRIMARY = "/exam-ans/mooc2/exam/exam-list";
    private static final String EXAM_LIST_PATH_FALLBACK = "/mooc2/exam/exam-list";
    private static final String GLOBAL_EXAM_LIST =
            "https://mooc1-api.chaoxing.com/exam-ans/exam/test/examcode/examlist";

    private static final int DEFAULT_MAX_COURSES = 20;
    private static final int HARD_MAX_COURSES = 30;
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 20000;
    private static final int MAX_REDIRECTS = 5;
    private static final int MAX_BODY_BYTES = 3 * 1024 * 1024;
    /** 两次同步开始的最小间隔（毫秒）；登录成功后重置，方便立即首次同步。 */
    private static final long MIN_SYNC_INTERVAL_MS = 12_000L;
    /** 相邻请求之间的礼貌停顿，降低触发学习通风控/反爬的概率。 */
    private static final long REQUEST_GAP_MS = 350L;

    private final Object syncLock = new Object();
    private final AtomicBoolean syncing = new AtomicBoolean(false);
    private final AtomicBoolean loginInFlight = new AtomicBoolean(false);
    private volatile long lastSyncStartedAt = 0L;

    // ------------------------------------------------------------------ 插件方法

    @PluginMethod
    public void status(PluginCall call) {
        Context ctx = getContext();
        JSObject ret = new JSObject();
        boolean loggedIn = ChaoxingSession.isLoggedIn(ctx);
        ret.put("loggedIn", loggedIn);
        long savedAt = ChaoxingSession.getSavedAt(ctx);
        ret.put("savedAt", savedAt > 0 ? (Object) savedAt : JSONObject.NULL);
        ret.put("supported", true);
        call.resolve(ret);
    }

    @PluginMethod
    public void login(PluginCall call) {
        Context ctx = getContext();
        if (ChaoxingSession.isLoggedIn(ctx)) {
            // 已登录时直接返回，避免打开登录页后又被自动检测立即关闭；切换账号请先 logout。
            JSObject ret = new JSObject();
            ret.put("loggedIn", true);
            ret.put("alreadyLoggedIn", true);
            long savedAt = ChaoxingSession.getSavedAt(ctx);
            ret.put("savedAt", savedAt > 0 ? (Object) savedAt : JSONObject.NULL);
            call.resolve(ret);
            return;
        }
        Activity activity = getActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            call.reject("当前无法打开登录页，请稍后重试", "UNAVAILABLE");
            return;
        }
        if (!loginInFlight.compareAndSet(false, true)) {
            call.reject("正在登录中，请稍候", "LOGIN_IN_PROGRESS");
            return;
        }
        Intent intent = new Intent(ctx, ChaoxingLoginActivity.class);
        intent.putExtra(ChaoxingLoginActivity.EXTRA_FROM, "sync");
        // ActivityResultLauncher 必须在主线程触发。
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                loginInFlight.set(false);
                call.reject("当前无法打开登录页，请稍后重试", "UNAVAILABLE");
                return;
            }
            try {
                startActivityForResult(call, intent, "handleLoginResult");
                if (getBridge() == null || getBridge().getSavedCall(call.getCallbackId()) == null) {
                    loginInFlight.set(false);
                }
            } catch (Exception e) {
                loginInFlight.set(false);
                call.reject("无法打开登录页，请稍后重试", "UNAVAILABLE");
            }
        });
    }

    /** 登录页返回：成功/取消都 resolve（返回 loggedIn 状态），只有异常才 reject。 */
    @ActivityCallback
    private void handleLoginResult(PluginCall call, ActivityResult result) {
        loginInFlight.set(false);
        if (call == null) return;
        Context ctx = getContext();
        boolean loggedIn = ChaoxingSession.isLoggedIn(ctx);
        if (loggedIn) {
            ChaoxingSession.saveFromWebView(ctx);
            synchronized (syncLock) {
                // 刚登录成功：清掉频率限制，让首次同步可以立刻进行。
                lastSyncStartedAt = 0L;
            }
        }
        boolean cancelled = result == null || result.getResultCode() != Activity.RESULT_OK;
        JSObject ret = new JSObject();
        ret.put("loggedIn", loggedIn);
        ret.put("cancelled", cancelled && !loggedIn);
        long savedAt = ChaoxingSession.getSavedAt(ctx);
        ret.put("savedAt", savedAt > 0 ? (Object) savedAt : JSONObject.NULL);
        call.resolve(ret);
    }

    @Override
    protected void handleOnDestroy() {
        loginInFlight.set(false);
        super.handleOnDestroy();
    }

    @PluginMethod
    public void logout(PluginCall call) {
        Activity activity = getActivity();
        Runnable finish = () -> {
            synchronized (syncLock) {
                lastSyncStartedAt = 0L;
            }
            JSObject ret = new JSObject();
            ret.put("loggedIn", false);
            call.resolve(ret);
        };
        Runnable task = () -> ChaoxingSession.logoutAsync(getContext(), finish);
        if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
            activity.runOnUiThread(task);
        } else {
            task.run();
        }
    }

    @PluginMethod
    public void fetchTasks(PluginCall call) {
        Integer maxCoursesOpt = call.getInt("maxCourses");
        int maxCourses = maxCoursesOpt == null ? DEFAULT_MAX_COURSES : maxCoursesOpt;
        maxCourses = Math.max(1, Math.min(HARD_MAX_COURSES, maxCourses));
        Boolean includeExamsOpt = call.getBoolean("includeExams");
        boolean includeExams = includeExamsOpt == null || includeExamsOpt;
        final int finalMaxCourses = maxCourses;
        final boolean finalIncludeExams = includeExams;

        synchronized (syncLock) {
            if (syncing.get()) {
                call.reject("正在同步中，请稍候", "BUSY");
                return;
            }
            long now = System.currentTimeMillis();
            long wait = lastSyncStartedAt + MIN_SYNC_INTERVAL_MS - now;
            if (lastSyncStartedAt > 0 && wait > 0) {
                long seconds = Math.max(1, (wait + 999) / 1000);
                call.reject("同步过于频繁，请 " + seconds + " 秒后再试", "RATE_LIMITED");
                return;
            }
            syncing.set(true);
            lastSyncStartedAt = now;
        }

        // Capacitor 插件方法本身在独立插件线程执行；这里再起线程与 JwxtImportPlugin 保持一致，
        // 并确保网络 I/O 不占用桥接/主线程。
        new Thread(() -> {
            try {
                JSObject result = doFetchTasks(finalMaxCourses, finalIncludeExams);
                call.resolve(result);
            } catch (SyncException e) {
                call.reject(e.getMessage(), e.code);
            } catch (Exception e) {
                call.reject(mapExceptionMessage(e), "NETWORK");
            } finally {
                syncing.set(false);
            }
        }, "classup-chaoxing-sync").start();
    }

    @PluginMethod
    public void openTask(PluginCall call) {
        String url = call.getString("url");
        String title = call.getString("title");
        if (!ChaoxingSession.isChaoxingUrl(url)) {
            call.reject("只能打开学习通页面", "INVALID_URL");
            return;
        }
        Context ctx = getContext();
        Activity activity = getActivity();
        if (activity == null) {
            call.reject("当前无法打开页面，请稍后重试", "UNAVAILABLE");
            return;
        }
        final String safeTitle = title == null ? "" : title;
        activity.runOnUiThread(() -> {
            try {
                // 冷启动后 CookieManager 可能为空：把加密保存的会话恢复进去（仅学习通域名）。
                ChaoxingSession.ensureCookiesInWebView(ctx, url);
                Intent intent = new Intent(ctx, ChaoxingTaskActivity.class);
                intent.putExtra(ChaoxingTaskActivity.EXTRA_URL, url);
                intent.putExtra(ChaoxingTaskActivity.EXTRA_TITLE, safeTitle);
                activity.startActivity(intent);
                JSObject ret = new JSObject();
                ret.put("opened", true);
                call.resolve(ret);
            } catch (Exception e) {
                call.reject("打开页面失败，请稍后重试", "UNAVAILABLE");
            }
        });
    }

    // ------------------------------------------------------------------ 同步主流程

    private JSObject doFetchTasks(int maxCourses, boolean includeExams) throws IOException, SyncException {
        Context ctx = getContext();
        String cookie = ChaoxingSession.getCookieHeader(ctx);
        if (cookie == null || cookie.isEmpty()) {
            throw new SyncException("AUTH_EXPIRED", "登录已失效，请重新登录学习通");
        }
        List<String> warnings = new ArrayList<>();
        List<ChaoxingParser.HomeworkItem> homeworks = new ArrayList<>();
        List<ChaoxingParser.ExamItem> exams = new ArrayList<>();
        Map<String, ChaoxingParser.ExamItem> examMap = new LinkedHashMap<>();
        List<ChaoxingParser.CourseItem> courses = new ArrayList<>();
        long now = System.currentTimeMillis();

        // 1) /base 校验登录态并取 fid（用于 mooc2 课程列表回退）。
        HttpResult base = httpRequest(BASE_URL, "GET", null, cookie, "https://i.chaoxing.com/");
        if (isAuthFailure(base)) throw authExpired();
        if (base.status != 200) {
            throw new SyncException("NETWORK", "无法连接学习通（HTTP " + base.status + "），请稍后重试");
        }
        String fid = extractFid(base.body);

        // 2) 课程列表：主路径 POST mooc1-1 固定表单；失败依次回退 mooc1、mooc2 GET。
        int lastStatus = 0;
        List<ChaoxingParser.CourseItem> parsed = new ArrayList<>();
        HttpResult coursePrimary = httpRequest(COURSELIST_PRIMARY, "POST", COURSELIST_FORM, cookie, BASE_URL);
        if (isAuthFailure(coursePrimary)) throw authExpired();
        lastStatus = coursePrimary.status;
        if (coursePrimary.status == 200) {
            parsed = ChaoxingParser.parseCourses(coursePrimary.body, "https://i.chaoxing.com");
        }
        if (parsed.isEmpty()) {
            pause();
            HttpResult courseFallback = httpRequest(COURSELIST_FALLBACK, "POST", COURSELIST_FORM, cookie, BASE_URL);
            if (isAuthFailure(courseFallback)) throw authExpired();
            lastStatus = courseFallback.status;
            if (courseFallback.status == 200) {
                parsed = ChaoxingParser.parseCourses(courseFallback.body, "https://i.chaoxing.com");
            }
        }
        if (parsed.isEmpty() && !fid.isEmpty()) {
            pause();
            String mooc2Url = COURSELIST_MOOC2 + "?courseType=1&courseFid=" + enc(fid)
                    + "&courseTeacherid=0&courseOrderBy=0";
            HttpResult courseMooc2 = httpRequest(mooc2Url, "GET", null, cookie, BASE_URL);
            if (isAuthFailure(courseMooc2)) throw authExpired();
            lastStatus = courseMooc2.status;
            if (courseMooc2.status == 200) {
                parsed = ChaoxingParser.parseCourses(courseMooc2.body, "https://i.chaoxing.com");
            }
        }
        if (parsed.isEmpty()) {
            if (lastStatus != 200) {
                throw new SyncException("NETWORK", "课程列表获取失败（HTTP " + lastStatus + "），请稍后重试");
            }
            warnings.add("未获取到课程列表：可能当前账号没有课程，或学习通页面已改版。");
            return buildResult(new ArrayList<>(), homeworks, exams, warnings);
        }
        if (parsed.size() > maxCourses) {
            warnings.add("课程较多：本次仅同步前 " + maxCourses + " 门（共 " + parsed.size()
                    + " 门），可稍后重试；未同步的课程不会影响已返回结果。");
            parsed = new ArrayList<>(parsed.subList(0, maxCourses));
        }
        courses.addAll(parsed);

        // 3) 逐课抓作业 + 课程内考试（顺序请求，带停顿）。
        Boolean perCourseExamSupported = null; // null=尚未判断，true=可用，false=不可用（停止后续尝试）
        int perCourseExamCourses = 0;
        for (ChaoxingParser.CourseItem course : parsed) {
            pause();
            HttpResult pageRes = httpRequest(course.pageUrl, "GET", null, cookie, BASE_URL);
            if (isAuthFailure(pageRes)) throw authExpired();
            if (pageRes.status != 200 || ChaoxingParser.looksLikePermissionDenied(pageRes.body)) {
                warnings.add("《" + safeCourseName(course) + "》课程页打开失败（HTTP " + pageRes.status
                        + "），已跳过该课程的作业与考试。");
                continue;
            }
            String pageHtml = pageRes.body;
            Map<String, String> hidden = ChaoxingParser.parseCourseContext(pageHtml);
            String cid = firstNonEmpty(hidden.get("courseid"), course.courseId);
            String clz = firstNonEmpty(hidden.get("clazzid"), course.clazzId);
            String cpi = firstNonEmpty(hidden.get("cpi"), course.cpi);
            String enc = safe(hidden.get("enc"));
            String openc = safe(hidden.get("openc"));
            String workEnc = safe(hidden.get("workEnc"));
            String examEnc = safe(hidden.get("examEnc"));
            String ut = firstNonEmpty(hidden.get("ut"), "s");
            String moocHost = ChaoxingParser.normalizeMoocHost(hidden.get("moocDomainName"));
            if (moocHost.isEmpty()) moocHost = defaultMoocHost(course.pageUrl);
            if (cid.isEmpty() || clz.isEmpty()) {
                warnings.add("《" + safeCourseName(course) + "》缺少课程参数（courseId/clazzId），已跳过。");
                continue;
            }

            // 作业列表：enc 必须用课程页隐藏域 workEnc（页面通用 enc 不通用）。
            if (workEnc.isEmpty()) {
                warnings.add("《" + safeCourseName(course) + "》未找到作业入口签名（可能未开放作业功能），已跳过该课作业。");
            } else {
                homeworks.addAll(fetchHomeworkForCourse(
                        course, cid, clz, cpi, enc, openc, workEnc, ut, moocHost, cookie, warnings));
            }

            // 考试列表：课程内考试入口未确认；发现 examEnc 或显式考试链接时尝试，失败后不再逐课重试。
            if (includeExams && !Boolean.FALSE.equals(perCourseExamSupported)) {
                String entryUrl = ChaoxingParser.extractExamEntryUrl(
                        pageHtml, "https://" + (moocHost.isEmpty() ? "mooc1.chaoxing.com" : moocHost));
                boolean hasCandidate = !examEnc.isEmpty() || entryUrl != null;
                if (hasCandidate) {
                    ExamAttempt attempt = tryPerCourseExams(
                            course, entryUrl, cid, clz, cpi, enc, openc, examEnc, ut, moocHost, cookie);
                    if (attempt.supported) {
                        perCourseExamSupported = true;
                        perCourseExamCourses += 1;
                        for (ChaoxingParser.ExamItem item : attempt.items) {
                            if (item.courseName == null || item.courseName.isEmpty()) {
                                item.courseName = safeCourseName(course);
                            }
                            putExam(examMap, item);
                        }
                    } else if (perCourseExamCourses == 0) {
                        // 仅当尚未有任何课程成功拿到课程内考试时才停止逐课尝试，
                        // 避免单门课临时失败把后续全部课程的考试抓取一票否决。
                        perCourseExamSupported = false;
                    }
                }
            }
        }

        // 4) 考试兜底：全校考试安排表（tr.dataTr）。无论课程内考试是否成功都请求一次，
        //    仅用于补充/兜底；与课程内结果按 标题+开始时间 去重，优先保留带课程名/直链的条目。
        if (includeExams) {
            boolean globalFetched = false;
            boolean globalLooksEmpty = false;
            String globalError = null;
            List<ChaoxingParser.ExamItem> globalExams = new ArrayList<>();
            try {
                pause();
                HttpResult gr = httpRequest(GLOBAL_EXAM_LIST, "GET", null, cookie, BASE_URL);
                if (isAuthFailure(gr)) throw authExpired();
                if (gr.status == 200) {
                    globalFetched = true;
                    globalLooksEmpty = ChaoxingParser.looksLikeEmptyList(gr.body);
                    globalExams = ChaoxingParser.parseExams(gr.body, "", GLOBAL_EXAM_LIST, System.currentTimeMillis());
                } else {
                    globalError = "HTTP " + gr.status;
                }
            } catch (SyncException se) {
                throw se;
            } catch (IOException ioe) {
                globalError = "网络异常";
            }
            for (ChaoxingParser.ExamItem item : globalExams) {
                if (item.courseName == null) item.courseName = "";
                putExam(examMap, item);
            }
            exams.addAll(examMap.values());

            boolean perCourseOk = perCourseExamCourses > 0;
            if (perCourseOk) {
                // 课程内考试列表已返回数据：即使全校表失败也不影响主要结果；仅在完全没有考试时提示。
                if (exams.isEmpty() && !globalFetched) {
                    warnings.add("考试信息暂时无法获取（" + (globalError == null ? "接口异常" : globalError)
                            + "），作业数据不受影响。");
                }
            } else if (globalFetched && !globalExams.isEmpty()) {
                warnings.add("考试列表为尽力解析：课程内考试入口未能确认，已改用全校考试安排兜底；"
                        + "可能缺少课程名/原页链接或遗漏个别考试，请以学习通官方页面为准。");
            } else if (globalFetched) {
                if (!globalLooksEmpty) {
                    warnings.add("未从考试接口解析到考试条目（可能暂无考试，或考试页面已改版）；作业数据不受影响，请以学习通官方页面为准。");
                }
                // 明确“暂无考试”页：不额外 warning，正常展示空态
            } else if (!exams.isEmpty()) {
                warnings.add("全校考试列表获取失败" + (globalError == null ? "" : "（" + globalError + "）")
                        + "，当前仅显示课程内解析到的考试。");
            } else {
                warnings.add("考试信息暂时无法获取" + (globalError == null ? "" : "（" + globalError + "）")
                        + "；作业数据不受影响，请以学习通官方页面为准。");
            }
        } else {
            exams.addAll(examMap.values());
        }

        return buildResult(courses, homeworks, exams, warnings);
    }

    // ------------------------------------------------------------------ 作业抓取

    private List<ChaoxingParser.HomeworkItem> fetchHomeworkForCourse(
            ChaoxingParser.CourseItem course, String cid, String clz, String cpi,
            String enc, String openc, String workEnc, String ut,
            String moocHost, String cookie, List<String> warnings) throws SyncException {
        List<ChaoxingParser.HomeworkItem> out = new ArrayList<>();
        // 作业列表接口固定在 mooc1.chaoxing.com；若课程页声明的 moocDomainName 不同，先试它再回退 mooc1。
        List<String> hosts = new ArrayList<>();
        if (!moocHost.isEmpty()) hosts.add(moocHost);
        if (!hosts.contains("mooc1.chaoxing.com")) hosts.add("mooc1.chaoxing.com");

        HttpResult res = null;
        String usedHost = moocHost;
        boolean permissionDenied = false;
        for (int i = 0; i < hosts.size(); i += 1) {
            if (i > 0) pause();
            String host = hosts.get(i);
            usedHost = host;
            String url = buildWorkListUrl(host, cid, clz, cpi, enc, openc, workEnc, ut);
            try {
                res = httpRequest(url, "GET", null, cookie, course.pageUrl);
            } catch (IOException ioe) {
                if (i == hosts.size() - 1) {
                    addWarning(warnings, "《" + safeCourseName(course) + "》作业列表请求失败（网络异常），已跳过该课作业。");
                    return out;
                }
                continue;
            }
            if (isAuthFailure(res)) throw authExpired();
            permissionDenied = ChaoxingParser.looksLikePermissionDenied(res.body);
            if (res.status == 200 && !permissionDenied) break;
            if (i == hosts.size() - 1) {
                String reason = permissionDenied ? "签名校验失败（页面可能改版）" : "HTTP " + res.status;
                addWarning(warnings, "《" + safeCourseName(course) + "》作业列表获取失败（" + reason + "），已跳过该课作业。");
                return out;
            }
        }
        if (res == null) return out;
        if (res.status != 200 || ChaoxingParser.looksLikePermissionDenied(res.body)) {
            addWarning(warnings, "《" + safeCourseName(course) + "》作业列表获取失败（HTTP " + res.status + "），已跳过该课作业。");
            return out;
        }
        List<ChaoxingParser.HomeworkItem> items = ChaoxingParser.parseWorkList(
                res.body, safeCourseName(course), cid, clz, usedHost, System.currentTimeMillis());
        if (items.isEmpty() && !ChaoxingParser.looksLikeEmptyList(res.body)) {
            addWarning(warnings, "《" + safeCourseName(course) + "》作业页未解析到条目（可能页面改版或确实没有作业），请以学习通官方页面为准。");
        }
        out.addAll(items);
        return out;
    }

    private String buildWorkListUrl(
            String host, String cid, String clz, String cpi,
            String enc, String openc, String workEnc, String ut) {
        StringBuilder sb = new StringBuilder("https://").append(host).append(WORK_LIST_PATH).append('?');
        appendQuery(sb, "courseId", cid, true);
        appendQuery(sb, "classId", clz, false);
        appendQuery(sb, "cpi", cpi, false);
        appendQuery(sb, "ut", firstNonEmpty(ut, "s"), false);
        appendQuery(sb, "openc", openc, false);
        appendQuery(sb, "enc", workEnc, false);
        appendQuery(sb, "t", String.valueOf(System.currentTimeMillis()), false);
        appendQuery(sb, "stuenc", enc, false);
        appendQuery(sb, "isdisplaytable", "2", false);
        return sb.toString();
    }

    // ------------------------------------------------------------------ 考试抓取

    private static final class ExamAttempt {
        boolean supported;
        List<ChaoxingParser.ExamItem> items = new ArrayList<>();
    }

    /**
     * 尝试课程内考试列表（结构未确认，最佳努力）：
     * 优先课程页里发现的显式考试入口 URL，其次按候选路径拼装
     * {@code {moocDomain}/exam-ans/mooc2/exam/exam-list} 与 {@code /mooc2/exam/exam-list}。
     * 首次课程失败后由调用方标记 perCourseExamSupported=false，后续课程不再重复试探。
     */
    private ExamAttempt tryPerCourseExams(
            ChaoxingParser.CourseItem course, String entryUrl, String cid, String clz, String cpi,
            String enc, String openc, String examEnc, String ut,
            String moocHost, String cookie) throws SyncException {
        ExamAttempt attempt = new ExamAttempt();
        String host = moocHost.isEmpty() ? "mooc1.chaoxing.com" : moocHost;
        String effectiveEnc = examEnc.isEmpty() ? enc : examEnc;
        List<String> candidates = new ArrayList<>();
        if (entryUrl != null && !entryUrl.isEmpty()) candidates.add(entryUrl);
        if (!effectiveEnc.isEmpty() || !cid.isEmpty()) {
            candidates.add(buildExamListUrl(host, EXAM_LIST_PATH_PRIMARY, cid, clz, cpi, enc, openc, effectiveEnc, ut));
            candidates.add(buildExamListUrl(host, EXAM_LIST_PATH_FALLBACK, cid, clz, cpi, enc, openc, effectiveEnc, ut));
        }
        List<String> unique = new ArrayList<>();
        for (String c : candidates) {
            if (c != null && !c.isEmpty() && !unique.contains(c)) unique.add(c);
        }
        for (int i = 0; i < unique.size(); i += 1) {
            if (i > 0) pause();
            String url = unique.get(i);
            HttpResult res;
            try {
                res = httpRequest(url, "GET", null, cookie, course.pageUrl);
            } catch (IOException ioe) {
                // 单个候选网络异常：尝试下一个候选；全部失败则视为不支持（外层会走全校兜底）
                continue;
            }
            if (isAuthFailure(res)) throw authExpired();
            if (res.status != 200 || ChaoxingParser.looksLikePermissionDenied(res.body)) {
                continue;
            }
            List<ChaoxingParser.ExamItem> parsed = ChaoxingParser.parseExams(
                    res.body, safeCourseName(course), url, System.currentTimeMillis());
            if (!parsed.isEmpty() || ChaoxingParser.looksLikeEmptyList(res.body)) {
                attempt.supported = true;
                for (ChaoxingParser.ExamItem item : parsed) {
                    if (item.url == null || item.url.isEmpty()) item.url = url;
                    attempt.items.add(item);
                }
                return attempt;
            }
            // HTTP 200 但既没有可识别考试条目也不是明确的空列表页：换下一个候选
        }
        attempt.supported = false;
        return attempt;
    }

    private String buildExamListUrl(
            String host, String path, String cid, String clz, String cpi,
            String enc, String openc, String examEnc, String ut) {
        StringBuilder sb = new StringBuilder("https://").append(host).append(path).append('?');
        appendQuery(sb, "courseId", cid, true);
        appendQuery(sb, "classId", clz, false);
        appendQuery(sb, "cpi", cpi, false);
        appendQuery(sb, "ut", firstNonEmpty(ut, "s"), false);
        appendQuery(sb, "openc", openc, false);
        appendQuery(sb, "enc", examEnc, false);
        appendQuery(sb, "t", String.valueOf(System.currentTimeMillis()), false);
        appendQuery(sb, "stuenc", enc, false);
        return sb.toString();
    }

    // ------------------------------------------------------------------ 结果转换（直接使用 ChaoxingParser 的模型类）

    private void putExam(Map<String, ChaoxingParser.ExamItem> examMap, ChaoxingParser.ExamItem item) {
        if (item == null || item.title == null || item.title.trim().isEmpty()) return;
        String key = item.title.trim() + "|" + (item.startAt == null ? safe(item.timeText) : item.startAt);
        if (examMap.containsKey(key)) {
            // 已有条目（通常来自课程内页面，带课程名/原页链接）优先；仅补全缺失字段。
            ChaoxingParser.ExamItem existing = examMap.get(key);
            if ((existing.courseName == null || existing.courseName.isEmpty())
                    && item.courseName != null && !item.courseName.isEmpty()) {
                existing.courseName = item.courseName;
            }
            if ((existing.url == null || existing.url.isEmpty()) && item.url != null && !item.url.isEmpty()) {
                existing.url = item.url;
            }
            return;
        }
        examMap.put(key, item);
    }

    private JSObject buildResult(
            List<ChaoxingParser.CourseItem> courses, List<ChaoxingParser.HomeworkItem> homeworks,
            List<ChaoxingParser.ExamItem> exams, List<String> warnings) {
        JSObject ret = new JSObject();
        ret.put("platform", "chaoxing");
        ret.put("syncedAt", OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        ret.put("warnings", stringsToArray(warnings));
        ret.put("courses", coursesToArray(courses));
        ret.put("homeworks", homeworksToArray(homeworks));
        ret.put("exams", examsToArray(exams));
        return ret;
    }

    private JSArray stringsToArray(List<String> values) {
        JSArray arr = new JSArray();
        if (values != null) {
            for (String v : values) {
                if (v != null && !v.trim().isEmpty()) arr.put(v.trim());
            }
        }
        return arr;
    }

    private JSArray coursesToArray(List<ChaoxingParser.CourseItem> courses) {
        JSArray arr = new JSArray();
        if (courses == null) return arr;
        for (ChaoxingParser.CourseItem c : courses) {
            JSObject o = new JSObject();
            o.put("id", safe(c.id));
            o.put("name", safe(c.name));
            o.put("teacher", safe(c.teacher));
            o.put("courseId", safe(c.courseId));
            o.put("classId", safe(c.clazzId));
            o.put("personId", safe(c.personId));
            o.put("cpi", safe(c.cpi));
            o.put("pageUrl", safe(c.pageUrl));
            arr.put(o);
        }
        return arr;
    }

    private JSArray homeworksToArray(List<ChaoxingParser.HomeworkItem> items) {
        JSArray arr = new JSArray();
        if (items == null) return arr;
        for (ChaoxingParser.HomeworkItem it : items) {
            JSObject o = new JSObject();
            o.put("id", safe(it.id));
            o.put("title", safe(it.title));
            o.put("courseName", safe(it.courseName));
            o.put("courseId", safe(it.courseId));
            o.put("clazzId", safe(it.clazzId));
            o.put("dueAt", it.dueAt == null ? JSONObject.NULL : it.dueAt);
            o.put("dueText", safe(it.dueText));
            o.put("dueEstimated", it.dueEstimated);
            o.put("expired", it.expired);
            o.put("status", safe(it.status));
            o.put("url", safe(it.url));
            arr.put(o);
        }
        return arr;
    }

    private JSArray examsToArray(List<ChaoxingParser.ExamItem> items) {
        JSArray arr = new JSArray();
        if (items == null) return arr;
        for (ChaoxingParser.ExamItem it : items) {
            JSObject o = new JSObject();
            o.put("id", safe(it.id));
            o.put("title", safe(it.title));
            o.put("courseName", safe(it.courseName));
            o.put("startAt", it.startAt == null ? JSONObject.NULL : it.startAt);
            o.put("endAt", it.endAt == null ? JSONObject.NULL : it.endAt);
            o.put("timeText", safe(it.timeText));
            o.put("status", safe(it.status));
            o.put("examStatus", safe(it.examStatus));
            o.put("answerStatus", safe(it.answerStatus));
            o.put("duration", safe(it.duration));
            o.put("mode", safe(it.mode));
            o.put("url", safe(it.url));
            arr.put(o);
        }
        return arr;
    }

    // ------------------------------------------------------------------ HTTP（只读）

    private static final class HttpResult {
        int status;
        String body = "";
        String url = "";
        String location;
    }

    private static final class SyncException extends Exception {
        final String code;

        SyncException(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    private SyncException authExpired() {
        // 服务端明确返回登录页/登录重定向：同步等待 CookieManager 清理完成（最多 1.5s），
        // 防止前端收到 AUTH_EXPIRED 后立刻点重新登录时读到残留旧 Cookie 陷入死循环。
        try {
            java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            Activity activity = getActivity();
            if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
                activity.runOnUiThread(() -> ChaoxingSession.logoutAsync(getContext(), latch::countDown));
            } else {
                ChaoxingSession.logoutAsync(getContext(), latch::countDown);
            }
            latch.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
            // 忽略清理异常
        }
        synchronized (syncLock) {
            lastSyncStartedAt = 0L;
        }
        return new SyncException("AUTH_EXPIRED", "登录已失效，请重新登录学习通");
    }

    /**
     * 发起只读 HTTP 请求并手动跟随重定向。只允许 GET 与课程列表的固定 POST；
     * 首次请求与每一跳重定向都强制校验学习通域名与 https，杜绝 Cookie 外泄和明文降级。
     */
    private HttpResult httpRequest(String url, String method, String body, String cookie, String referer) throws IOException {
        String current = validateAndUpgradeChaoxingUrl(url);
        String currentMethod = method;
        String currentBody = body;
        String currentReferer = referer;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop += 1) {
            HttpResult res = requestOnce(current, currentMethod, currentBody, cookie, currentReferer);
            if (res.status >= 300 && res.status < 400 && res.location != null && !res.location.isEmpty()) {
                String next;
                try {
                    next = new URL(new URL(current), res.location).toString();
                } catch (Exception e) {
                    throw new IOException("重定向地址异常");
                }
                next = validateAndUpgradeChaoxingUrl(next);
                currentReferer = current;
                current = next;
                // 301/302/303：POST 转 GET；307/308 保持原方法（但 POST 只允许课程列表端点）。
                if (res.status == 301 || res.status == 302 || res.status == 303) {
                    currentMethod = "GET";
                    currentBody = null;
                }
                continue;
            }
            res.url = current;
            return res;
        }
        throw new IOException("重定向次数过多");
    }

    private static String validateAndUpgradeChaoxingUrl(String rawUrl) throws IOException {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            throw new IOException("请求地址为空");
        }
        String trimmed = rawUrl.trim();
        if (trimmed.indexOf('\\') >= 0) {
            throw new IOException("非法请求地址");
        }
        URL parsed;
        try {
            parsed = new URL(trimmed);
        } catch (Exception e) {
            throw new IOException("请求地址异常");
        }
        if (parsed.getUserInfo() != null && !parsed.getUserInfo().isEmpty()) {
            throw new IOException("非法请求地址");
        }
        String protocol = parsed.getProtocol() == null ? "" : parsed.getProtocol().toLowerCase(Locale.ROOT);
        if (!"https".equals(protocol) && !"http".equals(protocol)) {
            throw new IOException("只允许访问学习通 HTTPS 地址");
        }
        if (!ChaoxingParser.isChaoxingHost(parsed.getHost())) {
            throw new IOException("已拦截非学习通站点请求");
        }
        if ("http".equals(protocol)) {
            return "https://" + trimmed.substring("http://".length());
        }
        return trimmed;
    }

    private HttpResult requestOnce(String url, String method, String body, String cookie, String referer) throws IOException {
        String safeUrl = validateAndUpgradeChaoxingUrl(url);
        String upperMethod = method == null ? "GET" : method.toUpperCase(Locale.ROOT);
        if (!"GET".equals(upperMethod) && !"POST".equals(upperMethod)) {
            throw new IOException("只读插件不允许该请求方法");
        }
        if ("POST".equals(upperMethod) && !isAllowedPostUrl(safeUrl)) {
            throw new IOException("只读插件不允许向该地址提交数据");
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(safeUrl).openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod(upperMethod);
            conn.setRequestProperty("User-Agent", ChaoxingSession.HTTP_USER_AGENT);
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6");
            // 明确不要压缩，避免手工解压；也避免服务端返回 br 无法解码。
            conn.setRequestProperty("Accept-Encoding", "identity");
            if (cookie != null && !cookie.isEmpty()) {
                conn.setRequestProperty("Cookie", cookie);
            }
            if (referer != null && !referer.isEmpty()) {
                conn.setRequestProperty("Referer", referer);
            }
            if ("POST".equals(upperMethod)) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                conn.setRequestProperty("X-Requested-With", "XMLHttpRequest");
                conn.setRequestProperty("Origin", "https://i.chaoxing.com");
                byte[] bytes = (body == null ? "" : body).getBytes(StandardCharsets.UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(bytes);
                }
            }
            int status = conn.getResponseCode();
            String location = conn.getHeaderField("Location");
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String responseBody = readLimited(stream, MAX_BODY_BYTES);
            HttpResult res = new HttpResult();
            res.status = status;
            res.body = responseBody;
            res.location = location;
            res.url = url;
            return res;
        } finally {
            conn.disconnect();
        }
    }

    /** 唯一允许的 POST：课程列表接口（只读查询，不修改任何数据）。 */
    private boolean isAllowedPostUrl(String url) {
        if (url == null) return false;
        try {
            URL parsed = new URL(url);
            if (!"https".equalsIgnoreCase(parsed.getProtocol())) return false;
            String host = parsed.getHost() == null ? "" : parsed.getHost().toLowerCase(Locale.ROOT);
            String path = parsed.getPath() == null ? "" : parsed.getPath();
            return ("mooc1-1.chaoxing.com".equals(host) || "mooc1.chaoxing.com".equals(host))
                    && "/mooc-ans/visit/courselistdata".equals(path);
        } catch (Exception e) {
            return false;
        }
    }

    private static String readLimited(InputStream stream, int maxBytes) throws IOException {
        if (stream == null) return "";
        try (InputStream input = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (total + read > maxBytes) {
                    out.write(buffer, 0, Math.max(0, maxBytes - total));
                    break;
                }
                out.write(buffer, 0, read);
                total += read;
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private boolean isAuthFailure(HttpResult res) {
        if (res == null) return false;
        String url = res.url == null ? "" : res.url.toLowerCase(Locale.ROOT);
        String location = res.location == null ? "" : res.location.toLowerCase(Locale.ROOT);
        if (url.contains("passport2.chaoxing.com") || location.contains("passport2.chaoxing.com")) {
            return true;
        }
        // 仅当响应体明确是登录页时才判定；不含登录页特征的空/错误响应按普通失败处理。
        return res.status == 200 && ChaoxingParser.looksLikeLoginPage(res.body);
    }

    private static String extractFid(String html) {
        if (html == null || html.isEmpty()) return "";
        try {
            String v = ChaoxingParser.jsValue(html, "fid");
            if (v != null && !v.isEmpty() && v.matches("\\d+")) return v;
        } catch (Exception ignored) {
            // 继续尝试正则
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)(?:[\"']fid[\"']\\s*:\\s*\"?|var\\s+fid\\s*=\\s*['\"]?)(\\d+)")
                .matcher(html);
        if (m.find()) return m.group(1);
        return "";
    }

    // ------------------------------------------------------------------ 小工具

    private static void pause() {
        try {
            Thread.sleep(REQUEST_GAP_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void addWarning(List<String> warnings, String message) {
        if (warnings == null || message == null || message.trim().isEmpty()) return;
        String msg = message.trim();
        if (!warnings.contains(msg)) warnings.add(msg);
    }

    private static void appendQuery(StringBuilder sb, String key, String value, boolean first) {
        if (!first) sb.append('&');
        sb.append(enc(key)).append('=').append(enc(value == null ? "" : value));
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return s == null ? "" : s;
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String firstNonEmpty(String... values) {
        if (values == null) return "";
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    private static String safeCourseName(ChaoxingParser.CourseItem course) {
        if (course == null) return "未命名课程";
        if (course.name == null || course.name.trim().isEmpty()) return "未命名课程";
        return course.name.trim();
    }

    private static String defaultMoocHost(String pageUrl) {
        if (pageUrl != null) {
            try {
                String host = new URL(pageUrl).getHost();
                if (host != null && ChaoxingParser.isChaoxingHost(host)
                        && !"i.chaoxing.com".equalsIgnoreCase(host)
                        && !"passport2.chaoxing.com".equalsIgnoreCase(host)) {
                    return host.toLowerCase(Locale.ROOT);
                }
            } catch (Exception ignored) {
                // 使用默认
            }
        }
        return "mooc1.chaoxing.com";
    }

    private static String mapExceptionMessage(Exception e) {
        if (e instanceof UnknownHostException || e instanceof SocketTimeoutException
                || e instanceof java.net.ConnectException || e instanceof SSLException) {
            return "网络连接失败，请检查网络后重试";
        }
        if (e instanceof IOException) {
            return "网络请求失败，请稍后重试";
        }
        return "同步失败，请稍后重试";
    }
}
