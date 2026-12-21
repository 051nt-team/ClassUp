import Capacitor
import Foundation
import UIKit
import WebKit

private struct ChaoxingFailure: Error {
    let code: String
    let message: String

    init(_ code: String, _ message: String) {
        self.code = code
        self.message = message
    }
}

private struct ChaoxingHTTPResponse {
    let status: Int
    let body: Data
    let url: URL
    let location: String?
}

private final class ChaoxingRedirectBlocker: NSObject, URLSessionTaskDelegate {
    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        completionHandler(nil)
    }
}

private enum ChaoxingBrowserMode {
    case login
    case task(URL)

    var title: String {
        switch self {
        case .login: return "登录学习通"
        case .task(_): return "学习通作业"
        }
    }
}

private final class ChaoxingBrowserViewController: UIViewController, WKNavigationDelegate {
    private let mode: ChaoxingBrowserMode
    private let completion: (Bool) -> Void
    private var webView: WKWebView!
    private var pollTimer: Timer?
    private var completed = false

    init(mode: ChaoxingBrowserMode, completion: @escaping (Bool) -> Void) {
        self.mode = mode
        self.completion = completion
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .fullScreen
    }

    required init?(coder: NSCoder) {
        nil
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        title = mode.title
        navigationItem.leftBarButtonItem = UIBarButtonItem(
            barButtonSystemItem: .close,
            target: self,
            action: #selector(close)
        )
        if case .login = mode {
            navigationItem.rightBarButtonItem = UIBarButtonItem(
                title: "完成登录",
                style: .done,
                target: self,
                action: #selector(checkLogin)
            )
        }

        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .default()
        webView = WKWebView(frame: .zero, configuration: configuration)
        webView.navigationDelegate = self
        webView.allowsBackForwardNavigationGestures = true
        webView.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(webView)
        NSLayoutConstraint.activate([
            webView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            webView.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            webView.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor),
            webView.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor)
        ])

        switch mode {
        case .login:
            webView.load(URLRequest(url: URL(string: Self.loginURL)!))
            pollTimer = Timer.scheduledTimer(withTimeInterval: 1.2, repeats: true) { [weak self] _ in
                self?.checkLogin()
            }
        case .task(let url):
            webView.load(URLRequest(url: url))
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        pollTimer?.invalidate()
        pollTimer = nil
    }

    func webView(
        _ webView: WKWebView,
        decidePolicyFor navigationAction: WKNavigationAction,
        decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
    ) {
        guard let url = navigationAction.request.url,
              let scheme = url.scheme?.lowercased(),
              scheme == "http" || scheme == "https"
        else {
            decisionHandler(.cancel)
            return
        }
        if case .task(_) = mode, !Self.isChaoxingHost(url.host) {
            decisionHandler(.cancel)
            return
        }
        decisionHandler(.allow)
    }

    @objc private func close() {
        switch mode {
        case .login:
            Task {
                let cookies = await Self.cookies()
                await MainActor.run {
                    self.finish(success: Self.hasAuthenticationCookies(cookies))
                }
            }
        case .task(_):
            dismiss(animated: true)
        }
    }

    @objc private func checkLogin() {
        guard case .login = mode, !completed else { return }
        Task {
            let cookies = await Self.cookies()
            guard Self.hasAuthenticationCookies(cookies) else { return }
            await MainActor.run { self.finish(success: true) }
        }
    }

    private func finish(success: Bool) {
        guard !completed else { return }
        completed = true
        pollTimer?.invalidate()
        pollTimer = nil
        dismiss(animated: true) { [completion] in completion(success) }
    }

    private static let loginURL = "https://passport2.chaoxing.com/login?refer=https%3A%2F%2Fi.chaoxing.com"

    private static func cookies() async -> [HTTPCookie] {
        await withCheckedContinuation { continuation in
            WKWebsiteDataStore.default().httpCookieStore.getAllCookies {
                continuation.resume(returning: $0)
            }
        }
    }

    private static func hasAuthenticationCookies(_ cookies: [HTTPCookie]) -> Bool {
        let values = Dictionary(
            cookies
                .filter { Self.isChaoxingHost($0.domain) }
                .map { ($0.name, $0.value) },
            uniquingKeysWith: { _, latest in latest }
        )
        return !(values["_uid"]?.isEmpty ?? true) && !(values["_d"]?.isEmpty ?? true)
    }

    private static func isChaoxingHost(_ rawHost: String?) -> Bool {
        guard let host = rawHost?.lowercased() else { return false }
        let normalized = host.hasPrefix(".") ? String(host.dropFirst()) : host
        return normalized == "chaoxing.com" || normalized.hasSuffix(".chaoxing.com")
    }
}

@objc(ChaoxingPlugin)
public final class ChaoxingPlugin: CAPPlugin, CAPBridgedPlugin {
    public let identifier = "ChaoxingPlugin"
    public let jsName = "Chaoxing"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "status", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "login", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "logout", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "fetchTasks", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "openTask", returnType: CAPPluginReturnPromise)
    ]

    private static let baseURL = "https://i.chaoxing.com/base"
    private static let primaryCourseList = "https://mooc1-1.chaoxing.com/mooc-ans/visit/courselistdata"
    private static let fallbackCourseList = "https://mooc1.chaoxing.com/mooc-ans/visit/courselistdata"
    private static let mooc2CourseList = "https://mooc2-ans.chaoxing.com/mooc2-ans/visit/courselistdata"
    private static let courseListForm =
        "courseType=1&courseFolderId=0&baseEducation=0&superstarClass=&courseFolderSize=0"
    private static let loginURL =
        "https://passport2.chaoxing.com/login?refer=https%3A%2F%2Fi.chaoxing.com"
    private static let timeout: TimeInterval = 20
    private static let maxBodyBytes = 3 * 1024 * 1024
    private static let maxRedirects = 5
    private static let minSyncInterval: TimeInterval = 12
    private static let savedAtKey = "classup.chaoxing.ios.savedAt"

    private let stateLock = NSLock()
    private var loginInProgress = false
    private var syncing = false
    private var lastSyncAt: Date?
    private var pendingLoginCall: CAPPluginCall?

    @objc public func status(_ call: CAPPluginCall) {
        Task {
            let cookies = await Self.cookies()
            let loggedIn = Self.hasAuthenticationCookies(cookies)
            let savedAt = loggedIn ? UserDefaults.standard.object(forKey: Self.savedAtKey) as? Double : nil
            call.resolve([
                "loggedIn": loggedIn,
                "savedAt": savedAt as Any? ?? NSNull(),
                "supported": true
            ])
        }
    }

    @objc public func login(_ call: CAPPluginCall) {
        Task { @MainActor in
            let cookies = await Self.cookies()
            if Self.hasAuthenticationCookies(cookies) {
                let savedAt = UserDefaults.standard.object(forKey: Self.savedAtKey) as? Double
                call.resolve([
                    "loggedIn": true,
                    "savedAt": savedAt as Any? ?? NSNull(),
                    "alreadyLoggedIn": true,
                    "cancelled": false
                ])
                return
            }
            guard self.beginLogin() else {
                call.reject("正在登录中，请稍候", "LOGIN_IN_PROGRESS")
                return
            }
            guard let presenter = self.topViewController() else {
                self.endLogin()
                call.reject("当前无法打开登录页，请稍后重试", "UNAVAILABLE")
                return
            }
            self.pendingLoginCall = call
            let controller = ChaoxingBrowserViewController(mode: .login) { [weak self] success in
                guard let self else { return }
                Task {
                    let authenticatedCookies = await Self.cookies()
                    let loggedIn = success && Self.hasAuthenticationCookies(authenticatedCookies)
                    if loggedIn {
                        UserDefaults.standard.set(Date().timeIntervalSince1970 * 1000, forKey: Self.savedAtKey)
                    }
                    self.pendingLoginCall?.resolve([
                        "loggedIn": loggedIn,
                        "savedAt": loggedIn
                            ? (UserDefaults.standard.object(forKey: Self.savedAtKey) as? Double as Any? ?? NSNull())
                            : NSNull(),
                        "cancelled": !loggedIn
                    ])
                    self.pendingLoginCall = nil
                    self.endLogin()
                }
            }
            presenter.present(UINavigationController(rootViewController: controller), animated: true)
        }
    }

    @objc public func logout(_ call: CAPPluginCall) {
        Task {
            let cookies = await Self.cookies().filter { Self.isChaoxingHost($0.domain) }
            await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
                let store = WKWebsiteDataStore.default().httpCookieStore
                guard !cookies.isEmpty else {
                    continuation.resume()
                    return
                }
                let group = DispatchGroup()
                cookies.forEach { cookie in
                    group.enter()
                    store.delete(cookie) { group.leave() }
                }
                group.notify(queue: .main) { continuation.resume() }
            }
            UserDefaults.standard.removeObject(forKey: Self.savedAtKey)
            self.resetSyncThrottle()
            call.resolve(["loggedIn": false])
        }
    }

    @objc public func fetchTasks(_ call: CAPPluginCall) {
        let maxCourses = min(30, max(1, call.getInt("maxCourses") ?? 20))
        if let rejectionCode = self.beginSync() {
            let message = rejectionCode == "RATE_LIMITED"
                ? "同步过于频繁，请稍后再试"
                : "正在同步中，请稍候"
            call.reject(message, rejectionCode)
            return
        }
        Task {
            defer { self.endSync() }
            do {
                let result = try await self.fetchTasks(maxCourses: maxCourses)
                call.resolve(result)
            } catch let failure as ChaoxingFailure {
                call.reject(failure.message, failure.code)
            } catch let error as URLError {
                let message = error.code == .timedOut
                    ? "连接学习通超时，请稍后重试"
                    : "网络连接失败，请检查网络后重试"
                call.reject(message, "NETWORK")
            } catch {
                call.reject("同步失败，请稍后重试", "NETWORK")
            }
        }
    }

    @objc public func openTask(_ call: CAPPluginCall) {
        guard
            let rawURL = call.getString("url"),
            let url = Self.validatedURL(rawURL),
            let host = url.host,
            Self.isChaoxingHost(host)
        else {
            call.reject("只能打开学习通页面", "INVALID_URL")
            return
        }
        Task { @MainActor in
            guard let presenter = self.topViewController() else {
                call.reject("当前无法打开页面，请稍后重试", "UNAVAILABLE")
                return
            }
            let controller = ChaoxingBrowserViewController(mode: .task(url)) { _ in }
            presenter.present(UINavigationController(rootViewController: controller), animated: true)
            call.resolve(["opened": true])
        }
    }

    private func fetchTasks(maxCourses: Int) async throws -> [String: Any] {
        let cookies = await Self.cookies()
        guard Self.hasAuthenticationCookies(cookies) else {
            throw ChaoxingFailure("AUTH_EXPIRED", "登录已失效，请重新登录学习通")
        }

        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 15
        configuration.timeoutIntervalForResource = Self.timeout
        configuration.httpShouldSetCookies = false
        let session = URLSession(
            configuration: configuration,
            delegate: ChaoxingRedirectBlocker(),
            delegateQueue: nil
        )
        defer { session.invalidateAndCancel() }

        var warnings: [String] = []
        let base = try await request(
            Self.baseURL,
            cookieJar: cookies,
            referer: "https://i.chaoxing.com/",
            session: session
        )
        try await checkAuthentication(base)
        guard base.status == 200 else {
            throw ChaoxingFailure("NETWORK", "无法连接学习通（HTTP \(base.status)），请稍后重试")
        }
        let fid = Self.capture(#"(?i)\bfid\s*[:=]\s*["']?([A-Za-z0-9_-]+)"#, in: Self.string(base.body)) ?? ""

        let courseForm = Data(Self.courseListForm.utf8)
        var parsedCourses = [ChaoxingCourseRecord]()
        var lastStatus = 0
        for endpoint in [Self.primaryCourseList, Self.fallbackCourseList] {
            let response = try await request(
                endpoint,
                method: "POST",
                body: courseForm,
                cookieJar: cookies,
                referer: Self.baseURL,
                session: session
            )
            try await checkAuthentication(response)
            lastStatus = response.status
            if response.status == 200 {
                parsedCourses = Self.parseCourses(Self.string(response.body))
            }
            if !parsedCourses.isEmpty { break }
            try await pause()
        }
        if parsedCourses.isEmpty, !fid.isEmpty {
            var components = URLComponents(string: Self.mooc2CourseList)!
            components.queryItems = [
                URLQueryItem(name: "courseType", value: "1"),
                URLQueryItem(name: "courseFid", value: fid),
                URLQueryItem(name: "courseTeacherid", value: "0"),
                URLQueryItem(name: "courseOrderBy", value: "0")
            ]
            let response = try await request(
                components.url!.absoluteString,
                cookieJar: cookies,
                referer: Self.baseURL,
                session: session
            )
            try await checkAuthentication(response)
            lastStatus = response.status
            if response.status == 200 {
                parsedCourses = Self.parseCourses(Self.string(response.body))
            }
        }
        guard !parsedCourses.isEmpty else {
            if lastStatus != 200 {
                throw ChaoxingFailure("NETWORK", "课程列表获取失败（HTTP \(lastStatus)），请稍后重试")
            }
            warnings.append("未获取到课程列表：可能当前账号没有课程，或学习通页面已改版。")
            return Self.result(courses: [], homeworks: [], warnings: warnings)
        }
        if parsedCourses.count > maxCourses {
            warnings.append("课程较多：本次仅同步前 \(maxCourses) 门（共 \(parsedCourses.count) 门）。")
            parsedCourses = Array(parsedCourses.prefix(maxCourses))
        }

        var homeworks = [[String: Any]]()
        for course in parsedCourses {
            try await pause()
            let page = try await request(
                course.pageURL,
                cookieJar: cookies,
                referer: Self.baseURL,
                session: session
            )
            try await checkAuthentication(page)
            guard page.status == 200 else {
                warnings.append("《\(course.name)》课程页打开失败（HTTP \(page.status)），已跳过。")
                continue
            }
            let context = Self.parseCourseContext(Self.string(page.body))
            let courseID = context["courseid"] ?? course.courseID
            let classID = context["clazzid"] ?? course.classID
            guard !courseID.isEmpty, !classID.isEmpty else {
                warnings.append("《\(course.name)》缺少课程参数，已跳过。")
                continue
            }
            guard let workEnc = context["workenc"], !workEnc.isEmpty else {
                warnings.append("《\(course.name)》未找到作业入口签名，已跳过该课作业。")
                continue
            }

            var hosts = [Self.normalizeMoocHost(context["moocdomainname"] ?? "")]
                .filter { !$0.isEmpty }
            if !hosts.contains("mooc1.chaoxing.com") { hosts.append("mooc1.chaoxing.com") }
            var parsed: [[String: Any]]?
            var workHTML = ""
            var failureReason = "网络异常"
            for host in hosts {
                var query = URLComponents(string: "https://\(host)/mooc2/work/list")!
                query.queryItems = [
                    URLQueryItem(name: "courseId", value: courseID),
                    URLQueryItem(name: "classId", value: classID),
                    URLQueryItem(name: "cpi", value: context["cpi"] ?? course.cpi),
                    URLQueryItem(name: "ut", value: context["ut"] ?? "s"),
                    URLQueryItem(name: "openc", value: context["openc"] ?? ""),
                    URLQueryItem(name: "enc", value: workEnc),
                    URLQueryItem(name: "t", value: String(Int(Date().timeIntervalSince1970 * 1000))),
                    URLQueryItem(name: "stuenc", value: context["enc"] ?? ""),
                    URLQueryItem(name: "isdisplaytable", value: "2")
                ]
                let response: ChaoxingHTTPResponse
                do {
                    response = try await request(
                        query.url!.absoluteString,
                        cookieJar: cookies,
                        referer: course.pageURL,
                        session: session
                    )
                } catch {
                    failureReason = "网络异常"
                    continue
                }
                try await checkAuthentication(response)
                if response.status == 200 {
                    workHTML = Self.string(response.body)
                    parsed = Self.parseHomeworks(workHTML, courseName: course.name,
                                                 courseID: courseID, classID: classID, baseHost: host)
                    break
                }
                failureReason = "HTTP \(response.status)"
                try await pause()
            }
            if let parsed {
                homeworks.append(contentsOf: parsed)
                if parsed.isEmpty && !Self.looksLikeEmptyList(workHTML) {
                    warnings.append("《\(course.name)》作业页未解析到条目，可能页面改版或暂无作业。")
                }
            } else {
                warnings.append("《\(course.name)》作业列表获取失败（\(failureReason)），已跳过。")
            }
        }

        return Self.result(
            courses: parsedCourses.map(\.json),
            homeworks: homeworks,
            warnings: warnings
        )
    }

    private func request(
        _ rawURL: String,
        method: String = "GET",
        body: Data? = nil,
        cookieJar: [HTTPCookie],
        referer: String?,
        session: URLSession
    ) async throws -> ChaoxingHTTPResponse {
        guard var currentURL = Self.validatedURL(rawURL) else {
            throw ChaoxingFailure("NETWORK", "已拦截非学习通站点请求")
        }
        guard method == "GET" || method == "POST" else {
            throw ChaoxingFailure("NETWORK", "只读同步不允许该请求方法")
        }
        var currentMethod = method
        var currentBody = body
        var currentReferer = referer
        for _ in 0...Self.maxRedirects {
            let response = try await requestOnce(
                currentURL,
                method: currentMethod,
                body: currentBody,
                cookieJar: cookieJar,
                referer: currentReferer,
                session: session
            )
            if (300..<400).contains(response.status), let location = response.location {
                guard let nextURL = URL(string: location, relativeTo: currentURL)?.absoluteURL,
                      let validated = Self.validatedURL(nextURL.absoluteString)
                else {
                    throw ChaoxingFailure("NETWORK", "已拦截非学习通站点跳转")
                }
                currentReferer = currentURL.absoluteString
                currentURL = validated
                if [301, 302, 303].contains(response.status) {
                    currentMethod = "GET"
                    currentBody = nil
                }
                continue
            }
            return response
        }
        throw ChaoxingFailure("NETWORK", "学习通重定向次数过多")
    }

    private func requestOnce(
        _ url: URL,
        method: String,
        body: Data?,
        cookieJar: [HTTPCookie],
        referer: String?,
        session: URLSession
    ) async throws -> ChaoxingHTTPResponse {
        guard let host = url.host else {
            throw ChaoxingFailure("NETWORK", "学习通请求地址异常")
        }
        if method == "POST" {
            guard
                (host == "mooc1-1.chaoxing.com" || host == "mooc1.chaoxing.com"),
                url.path == "/mooc-ans/visit/courselistdata"
            else {
                throw ChaoxingFailure("NETWORK", "只读同步不允许向该地址提交数据")
            }
        }
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.httpBody = body
        request.timeoutInterval = Self.timeout
        request.setValue(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
            forHTTPHeaderField: "User-Agent"
        )
        request.setValue("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8", forHTTPHeaderField: "Accept")
        request.setValue("zh-CN,zh;q=0.9,en;q=0.6", forHTTPHeaderField: "Accept-Language")
        var cookieValues = [String: String]()
        for cookie in cookieJar where Self.cookie(cookie, matches: url) {
            cookieValues[cookie.name] = cookie.value
        }
        if !cookieValues.isEmpty {
            request.setValue(
                cookieValues.map { "\($0.key)=\($0.value)" }.joined(separator: "; "),
                forHTTPHeaderField: "Cookie"
            )
        }
        if let referer { request.setValue(referer, forHTTPHeaderField: "Referer") }
        if method == "POST" {
            request.setValue("application/x-www-form-urlencoded; charset=UTF-8", forHTTPHeaderField: "Content-Type")
            request.setValue("XMLHttpRequest", forHTTPHeaderField: "X-Requested-With")
            request.setValue("https://i.chaoxing.com", forHTTPHeaderField: "Origin")
        }

        let (bytes, response) = try await session.bytes(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw ChaoxingFailure("NETWORK", "学习通响应异常，请稍后重试")
        }
        if http.expectedContentLength > Int64(Self.maxBodyBytes) {
            bytes.task.cancel()
            throw ChaoxingFailure("NETWORK", "学习通响应内容过大，请稍后重试")
        }
        var data = Data()
        if http.expectedContentLength > 0 {
            data.reserveCapacity(min(Int(http.expectedContentLength), Self.maxBodyBytes))
        }
        for try await byte in bytes {
            guard data.count < Self.maxBodyBytes else {
                bytes.task.cancel()
                throw ChaoxingFailure("NETWORK", "学习通响应内容过大，请稍后重试")
            }
            data.append(byte)
        }
        return ChaoxingHTTPResponse(
            status: http.statusCode,
            body: data,
            url: http.url ?? url,
            location: http.value(forHTTPHeaderField: "Location")
        )
    }

    private func checkAuthentication(_ response: ChaoxingHTTPResponse) async throws {
        let host = response.url.host?.lowercased() ?? ""
        let body = Self.string(response.body).lowercased()
        if host == "passport2.chaoxing.com"
            || response.url.path.lowercased().contains("login")
            || body.contains("passport2.chaoxing.com/login") {
            await Self.clearCookies()
            UserDefaults.standard.removeObject(forKey: Self.savedAtKey)
            self.resetSyncThrottle()
            throw ChaoxingFailure("AUTH_EXPIRED", "登录已失效，请重新登录学习通")
        }
    }

    private func beginLogin() -> Bool {
        self.stateLock.lock()
        defer { self.stateLock.unlock() }
        guard !self.loginInProgress else { return false }
        self.loginInProgress = true
        return true
    }

    private func endLogin() {
        self.stateLock.lock()
        self.loginInProgress = false
        self.stateLock.unlock()
    }

    private func beginSync() -> String? {
        self.stateLock.lock()
        defer { self.stateLock.unlock() }
        guard !self.syncing else { return "BUSY" }
        if let lastSyncAt = self.lastSyncAt {
            let wait = Self.minSyncInterval - Date().timeIntervalSince(lastSyncAt)
            if wait > 0 {
                return "RATE_LIMITED"
            }
        }
        self.syncing = true
        self.lastSyncAt = Date()
        return nil
    }

    private func endSync() {
        self.stateLock.lock()
        self.syncing = false
        self.stateLock.unlock()
    }

    private func resetSyncThrottle() {
        self.stateLock.lock()
        self.lastSyncAt = nil
        self.stateLock.unlock()
    }

    @MainActor
    private func topViewController() -> UIViewController? {
        var current = bridge?.viewController
        while let presented = current?.presentedViewController {
            current = presented
        }
        return current
    }

    private func pause() async throws {
        try await Task.sleep(nanoseconds: 350_000_000)
    }

    private static func cookies() async -> [HTTPCookie] {
        await withCheckedContinuation { continuation in
            WKWebsiteDataStore.default().httpCookieStore.getAllCookies {
                continuation.resume(returning: $0)
            }
        }
    }

    private static func clearCookies() async {
        let cookies = await cookies().filter { isChaoxingHost($0.domain) }
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            let store = WKWebsiteDataStore.default().httpCookieStore
            guard !cookies.isEmpty else {
                continuation.resume()
                return
            }
            let group = DispatchGroup()
            cookies.forEach { cookie in
                group.enter()
                store.delete(cookie) { group.leave() }
            }
            group.notify(queue: .main) { continuation.resume() }
        }
    }

    private static func hasAuthenticationCookies(_ cookies: [HTTPCookie]) -> Bool {
        let values = Dictionary(
            cookies.filter { isChaoxingHost($0.domain) }.map { ($0.name, $0.value) },
            uniquingKeysWith: { _, latest in latest }
        )
        return !(values["_uid"]?.isEmpty ?? true) && !(values["_d"]?.isEmpty ?? true)
    }

    private static func cookie(_ cookie: HTTPCookie, matches url: URL) -> Bool {
        guard let host = url.host?.lowercased(), isChaoxingHost(cookie.domain) else { return false }
        let domain = cookie.domain.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
        let domainMatches = host == domain || host.hasSuffix(".\(domain)")
        let pathMatches = url.path.hasPrefix(cookie.path)
        let secureMatches = !cookie.isSecure || url.scheme?.lowercased() == "https"
        let unexpired = cookie.expiresDate.map { $0 > Date() } ?? true
        return domainMatches && pathMatches && secureMatches && unexpired
    }

    private static func isChaoxingHost(_ rawHost: String?) -> Bool {
        guard let host = rawHost?.lowercased() else { return false }
        return host == "chaoxing.com" || host.hasSuffix(".chaoxing.com")
    }

    private static func validatedURL(_ raw: String) -> URL? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !trimmed.contains("\\"),
              var components = URLComponents(string: trimmed),
              let scheme = components.scheme?.lowercased(),
              let host = components.host?.lowercased(),
              scheme == "http" || scheme == "https",
              isChaoxingHost(host),
              components.user == nil,
              components.password == nil,
              components.port == nil
        else {
            return nil
        }
        if scheme == "http" { components.scheme = "https" }
        return components.url
    }

    private static func parseCourses(_ html: String) -> [ChaoxingCourseRecord] {
        let pattern = #"(?is)(?:href\s*=\s*["']|["'])([^"'<> \t\r\n]*stucoursemiddle\?[^"'<> \t\r\n]+)["']"#
        let links = matches(pattern, in: html)
        var courses = [ChaoxingCourseRecord]()
        var seen = Set<String>()
        for linkMatch in links {
            let link = group(1, from: linkMatch, in: html)
            guard let url = URL(string: unescape(link), relativeTo: URL(string: "https://i.chaoxing.com")),
                  let components = URLComponents(url: url, resolvingAgainstBaseURL: true)
            else { continue }
            let query = Dictionary(
                components.queryItems?.map { ($0.name.lowercased(), $0.value ?? "") } ?? [],
                uniquingKeysWith: { first, _ in first }
            )
            let courseID = query["courseid"] ?? query["course_id"] ?? ""
            let classID = query["clazzid"] ?? query["classid"] ?? ""
            guard !courseID.isEmpty, !classID.isEmpty else { continue }
            let key = "\(courseID)|\(classID)"
            guard !seen.contains(key) else { continue }
            seen.insert(key)

            let position = linkMatch.range.location + linkMatch.range.length
            let rest = (html as NSString).substring(from: min((html as NSString).length, position))
            let segment = String(rest.prefix(2400).components(separatedBy: "</li>").first ?? rest)
            let name = firstNonEmpty(
                titleForClass("course-name", in: segment),
                titleForClass("course-title", in: segment),
                titleForClass("title", in: segment),
                "未命名课程"
            )
            let teacher = firstNonEmpty(
                titleForClass("teacher", in: segment),
                titleForClass("line2", in: segment),
                ""
            )
            let pageURL = validatedURL(url.absoluteString)?.absoluteString
                ?? "https://mooc1.chaoxing.com/visit/stucoursemiddle?courseid=\(courseID)&clazzid=\(classID)"
            courses.append(ChaoxingCourseRecord(
                courseID: courseID,
                classID: classID,
                cpi: query["cpi"] ?? "",
                name: name,
                teacher: teacher,
                pageURL: pageURL
            ))
        }
        if !courses.isEmpty { return courses }

        for item in matches(#"(?is)<li\b[^>]*>"#, in: html) {
            let tag = group(0, from: item, in: html)
            let courseID = attribute("courseid", in: tag)
                ?? attribute("data-courseid", in: tag)
                ?? ""
            let classID = attribute("clazzid", in: tag)
                ?? attribute("classid", in: tag)
                ?? attribute("data-clazzid", in: tag)
                ?? ""
            guard !courseID.isEmpty, !classID.isEmpty else { continue }
            let key = "\(courseID)|\(classID)"
            guard seen.insert(key).inserted else { continue }
            let start = item.range.location
            let remainder = (html as NSString).substring(from: start)
            let block = String(remainder.prefix(4000).components(separatedBy: "</li>").first ?? remainder)
            let href = capture(#"(?is)href\s*=\s*["']([^"']*stucoursemiddle[^"']*)["']"#, in: block)
            let fallbackURL = "https://mooc1.chaoxing.com/visit/stucoursemiddle?courseid=\(courseID)&clazzid=\(classID)"
            courses.append(ChaoxingCourseRecord(
                courseID: courseID,
                classID: classID,
                cpi: attribute("cpi", in: tag) ?? "",
                name: firstNonEmpty(titleForClass("course-name", in: block),
                                    titleForClass("course-title", in: block), "未命名课程"),
                teacher: titleForClass("teacher", in: block),
                pageURL: href.flatMap { normalizePageURL($0, baseHost: "i.chaoxing.com") } ?? fallbackURL
            ))
        }
        return courses
    }

    private static func parseCourseContext(_ html: String) -> [String: String] {
        let keys = [
            "courseid", "courseId", "clazzid", "clazzId", "cpi", "enc", "openc",
            "workEnc", "ut", "moocDomainName", "moocDomain"
        ]
        var result = [String: String]()
        for key in keys {
            let escaped = NSRegularExpression.escapedPattern(for: key)
            let inputPattern = #"(?is)<input\b[^>]*(?:id|name)\s*=\s*["']\#(escaped)["'][^>]*>"#
            if let tagMatch = matches(inputPattern, in: html).first {
                let tag = group(0, from: tagMatch, in: html)
                if let value = attribute("value", in: tag), !value.isEmpty {
                    result[key.lowercased()] = unescape(value)
                    continue
                }
            }
            let scriptPattern = #"(?is)["']?\#(escaped)["']?\s*[:=]\s*["']([^"']{1,512})["']"#
            if let value = capture(scriptPattern, in: html), !value.isEmpty {
                result[key.lowercased()] = unescape(value)
            }
        }
        if result["courseid"] == nil { result["courseid"] = result["courseId"] }
        if result["clazzid"] == nil { result["clazzid"] = result["clazzId"] }
        if result["moocdomainname"] == nil { result["moocdomainname"] = result["moocdomain"] }
        if result["workenc"] == nil { result["workenc"] = result["workEnc"] }
        return result
    }

    private static func parseHomeworks(
        _ html: String,
        courseName: String,
        courseID: String,
        classID: String,
        baseHost: String
    ) -> [[String: Any]] {
        let goTaskRanges = matches(#"(?i)go\s*Task\s*\(\s*this\s*\)"#, in: html)
        var blocks = [String]()
        let source = html as NSString
        let listItemStarts = matches(#"(?is)<li\b[^>]*>"#, in: html)
        for match in goTaskRanges {
            let start = listItemStarts.last(where: { $0.range.location <= match.range.location })?.range.location
                ?? max(0, match.range.location - 300)
            let closing = source.range(of: "</li>", options: .caseInsensitive, range: NSRange(
                location: match.range.location,
                length: max(0, source.length - match.range.location)
            ))
            let end = closing.location == NSNotFound
                ? min(source.length, match.range.location + 4000)
                : min(source.length, closing.location + closing.length)
            if end > start { blocks.append(source.substring(with: NSRange(location: start, length: end - start))) }
        }

        if blocks.isEmpty {
            let anchorPattern = #"(?is)<a\b[^>]*href\s*=\s*["']([^"']*(?:work/task|work/view|workId=|workid=|/work/do|work-ans)[^"']*)["'][^>]*>[\s\S]*?</a>"#
            for anchorMatch in matches(anchorPattern, in: html) {
                let anchor = group(0, from: anchorMatch, in: html)
                guard let href = capture(#"(?is)href\s*=\s*["']([^"']+)["']"#, in: anchor),
                      let url = normalizePageURL(href, baseHost: baseHost)
                else { continue }
                blocks.append("<a href=\"\(url)\">\(anchor)</a>")
            }
        }

        var tasks = [[String: Any]]()
        var seen = Set<String>()
        for block in blocks {
            var rawURL = attribute("data", in: block)
            if rawURL == nil {
                rawURL = capture(#"(?is)href\s*=\s*["']([^"']+)["']"#, in: block)
            }
            guard let rawURL, let url = normalizePageURL(rawURL, baseHost: baseHost),
                  let validated = validatedURL(url)
            else { continue }
            let plainText = stripTags(block)
            var title = firstNonEmpty(
                contentForClass("overhidden2", in: block),
                contentForClass("work-title", in: block),
                contentForClass("work-name", in: block),
                attribute("title", in: block) ?? "",
                "未命名作业"
            )
            title = cleanText(title)
            let statusWords = [
                "已完成", "已提交", "待批阅", "已批阅", "已批改", "未提交", "待提交",
                "进行中", "已过期", "已截止", "已结束", "未开始", "待完成", "已失效", "已关闭"
            ]
            let detailText = plainText.replacingOccurrences(of: title, with: " ")
            let status = statusWords.first(where: { detailText.contains($0) }) ?? ""
            let due = parseDue(detailText)
            let workID = URLComponents(url: validated, resolvingAgainstBaseURL: false)?
                .queryItems?.first(where: { ["workid", "work_id", "answerid", "id"].contains($0.name.lowercased()) })?.value
                ?? ""
            let stable = workID.isEmpty
                ? "hw-\(stableHash("\(courseID)|\(classID)|\(validated.absoluteString)|\(title)"))"
                : "hw-\(courseID)-\(workID)"
            guard seen.insert(validated.absoluteString).inserted else { continue }
            tasks.append([
                "id": stable,
                "title": title,
                "courseName": courseName,
                "courseId": courseID,
                "clazzId": classID,
                "dueAt": due.iso as Any? ?? NSNull(),
                "dueText": due.text,
                "dueEstimated": due.estimated,
                "expired": due.expired || status.contains("已过期") || status.contains("已截止") || status.contains("已结束"),
                "status": status,
                "url": validated.absoluteString
            ])
        }
        return tasks
    }

    private static func parseDue(_ text: String) -> (iso: String?, text: String, estimated: Bool, expired: Bool) {
        if let relative = capture(#"(?:剩余(?:时间)?|还剩)[^\d<>]{0,8}((?:\d+\s*(?:天|小时|时|分钟|分)\s*){1,4})"#, in: text) {
            let day = Int(capture(#"(\d+)\s*天"#, in: relative) ?? "") ?? 0
            let hour = Int(capture(#"(\d+)\s*(?:小时|时)"#, in: relative) ?? "") ?? 0
            let minute = Int(capture(#"(\d+)\s*(?:分钟|分)"#, in: relative) ?? "") ?? 0
            let dueDate = Date().addingTimeInterval(TimeInterval(day * 86400 + hour * 3600 + minute * 60))
            return (formatDate(dueDate), cleanText(relative), true, false)
        }
        let pattern = #"(\d{4})\s*[-/年.]\s*(\d{1,2})\s*[-/月.]\s*(\d{1,2})\s*日?\s*(?:(\d{1,2})\s*[:：]\s*(\d{2}))?"#
        if let match = matches(pattern, in: text).first,
           let year = Int(group(1, from: match, in: text)),
           let month = Int(group(2, from: match, in: text)),
           let day = Int(group(3, from: match, in: text)) {
            let hour = Int(group(4, from: match, in: text)) ?? 23
            let minute = Int(group(5, from: match, in: text)) ?? 59
            var parts = DateComponents()
            parts.timeZone = TimeZone(identifier: "Asia/Shanghai")
            parts.year = year
            parts.month = month
            parts.day = day
            parts.hour = hour
            parts.minute = minute
            if let date = Calendar(identifier: .gregorian).date(from: parts) {
                return (formatDate(date), cleanText(group(0, from: match, in: text)), false, date < Date())
            }
        }
        return (nil, "", false, false)
    }

    private static func result(
        courses: [[String: Any]],
        homeworks: [[String: Any]],
        warnings: [String]
    ) -> [String: Any] {
        [
            "platform": "chaoxing",
            "syncedAt": ISO8601DateFormatter().string(from: Date()),
            "warnings": warnings,
            "courses": courses,
            "homeworks": homeworks,
            "exams": []
        ]
    }

    private static func normalizeMoocHost(_ raw: String) -> String {
        var host = raw.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        host = host.replacingOccurrences(of: #"^https?://"#, with: "", options: .regularExpression)
        host = host.split(separator: "/").first.map(String.init) ?? ""
        return isChaoxingHost(host) ? host : ""
    }

    private static func normalizePageURL(_ raw: String, baseHost: String) -> String? {
        let decoded = unescape(raw).replacingOccurrences(of: "&amp;", with: "&")
        let base = URL(string: "https://\(normalizeMoocHost(baseHost).isEmpty ? "mooc1.chaoxing.com" : normalizeMoocHost(baseHost))")
        guard let url = URL(string: decoded, relativeTo: base)?.absoluteURL,
              let validated = validatedURL(url.absoluteString)
        else { return nil }
        return validated.absoluteString
    }

    private static func looksLikeEmptyList(_ html: String) -> Bool {
        ["暂无作业", "没有作业", "暂无任务", "没有任务", "暂时没有"].contains { html.contains($0) }
    }

    private static func formatDate(_ date: Date) -> String {
        let formatter = ISO8601DateFormatter()
        formatter.timeZone = TimeZone(identifier: "Asia/Shanghai")
        formatter.formatOptions = [.withInternetDateTime]
        return formatter.string(from: date)
    }

    private static func string(_ data: Data) -> String {
        String(data: data, encoding: .utf8) ?? String(decoding: data, as: UTF8.self)
    }

    private static func capture(_ pattern: String, in text: String) -> String? {
        guard let match = matches(pattern, in: text).first, match.numberOfRanges > 1 else { return nil }
        return group(1, from: match, in: text)
    }

    private static func matches(_ pattern: String, in text: String) -> [NSTextCheckingResult] {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return [] }
        return regex.matches(in: text, range: NSRange(text.startIndex..., in: text))
    }

    private static func group(_ index: Int, from match: NSTextCheckingResult, in text: String) -> String {
        guard index < match.numberOfRanges,
              let range = Range(match.range(at: index), in: text)
        else { return "" }
        return String(text[range])
    }

    private static func attribute(_ name: String, in tag: String) -> String? {
        let escaped = NSRegularExpression.escapedPattern(for: name)
        guard let match = matches(
            #"(?is)\b\#(escaped)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))"#,
            in: tag
        ).first else { return nil }
        for index in 1..<match.numberOfRanges {
            let value = group(index, from: match, in: tag)
            if !value.isEmpty { return value }
        }
        return nil
    }

    private static func titleForClass(_ className: String, in html: String) -> String {
        let escaped = NSRegularExpression.escapedPattern(for: className)
        let pattern = #"(?is)<([a-z][a-z0-9]*)\b[^>]*class\s*=\s*["'][^"']*\#(escaped)[^"']*["'][^>]*>([\s\S]*?)</\1>"#
        if let match = matches(pattern, in: html).first {
            let title = attribute("title", in: String(html[Range(match.range, in: html)!]))
            if let title, !title.isEmpty { return cleanText(title) }
            return cleanText(group(2, from: match, in: html))
        }
        return ""
    }

    private static func contentForClass(_ className: String, in html: String) -> String {
        titleForClass(className, in: html)
    }

    private static func stripTags(_ html: String) -> String {
        let noScripts = html.replacingOccurrences(
            of: #"(?is)<(script|style)\b[^>]*>[\s\S]*?</\1>"#,
            with: " ",
            options: .regularExpression
        )
        return cleanText(noScripts.replacingOccurrences(of: #"(?is)<[^>]+>"#, with: " ", options: .regularExpression))
    }

    private static func cleanText(_ text: String) -> String {
        unescape(text)
            .replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func unescape(_ text: String) -> String {
        var result = text
        let named = ["&amp;": "&", "&lt;": "<", "&gt;": ">", "&quot;": "\"", "&#39;": "'", "&nbsp;": " "]
        for (entity, value) in named { result = result.replacingOccurrences(of: entity, with: value) }
        for match in matches(#"&#(x[0-9a-fA-F]+|\d+);"#, in: result).reversed() {
            guard let range = Range(match.range, in: result) else { continue }
            let raw = group(1, from: match, in: result)
            let scalar: UInt32?
            if raw.lowercased().hasPrefix("x") {
                scalar = UInt32(raw.dropFirst(), radix: 16)
            } else {
                scalar = UInt32(raw)
            }
            if let scalar, let unicode = UnicodeScalar(scalar) {
                result.replaceSubrange(range, with: String(unicode))
            }
        }
        return result
    }

    private static func firstNonEmpty(_ values: String...) -> String {
        values.first(where: { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }) ?? ""
    }

    private static func stableHash(_ input: String) -> String {
        var hash: UInt64 = 14_695_981_039_346_656_037
        for byte in input.utf8 {
            hash ^= UInt64(byte)
            hash = hash &* 1_099_511_628_211
        }
        return String(hash, radix: 16)
    }
}

private struct ChaoxingCourseRecord {
    let courseID: String
    let classID: String
    let cpi: String
    let name: String
    let teacher: String
    let pageURL: String

    var json: [String: Any] {
        [
            "id": "course-\(courseID)-\(classID)",
            "name": name,
            "teacher": teacher,
            "courseId": courseID,
            "classId": classID,
            "cpi": cpi,
            "pageUrl": pageURL
        ]
    }
}
