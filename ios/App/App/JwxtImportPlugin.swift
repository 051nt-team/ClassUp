import Capacitor
import Foundation
import Security

private struct JwxtImportFailure: Error {
    let message: String

    init(_ message: String) {
        self.message = message
    }
}

private struct JwxtHTTPResponse {
    let status: Int
    let body: Data
    let location: String?
}

private final class JwxtRedirectBlocker: NSObject, URLSessionTaskDelegate {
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

@objc(JwxtImportPlugin)
public final class JwxtImportPlugin: CAPPlugin, CAPBridgedPlugin {
    public let identifier = "JwxtImportPlugin"
    public let jsName = "JwxtImport"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "importTimetable", returnType: CAPPluginReturnPromise)
    ]

    private static let jwBase = "https://zfjw.xupt.edu.cn"
    private static let authOrigin = "https://auth.xupt.edu.cn"
    private static let authBase = "\(authOrigin)/esc-sso"
    private static let timeout: TimeInterval = 20
    private static let maxBodyBytes = 5 * 1024 * 1024

    private let importLock = NSLock()
    private var importing = false

    @objc public func importTimetable(_ call: CAPPluginCall) {
        guard
            let username = call.getString("username")?.trimmingCharacters(in: .whitespacesAndNewlines),
            !username.isEmpty,
            let password = call.getString("password"),
            !password.isEmpty
        else {
            call.reject("请填写学号和密码")
            return
        }

        guard beginImport() else {
            call.reject("正在导入课表，请稍候")
            return
        }

        Task {
            defer { self.endImport() }
            do {
                let timetable = try await self.fetchTimetable(username: username, password: password)
                call.resolve(["data": timetable])
            } catch let failure as JwxtImportFailure {
                call.reject(failure.message)
            } catch let error as URLError {
                if Self.isNetworkError(error.code) {
                    call.reject("网络连接失败，请检查网络后重试")
                } else {
                    call.reject("导入失败，请稍后重试")
                }
            } catch {
                call.reject("导入失败，请稍后重试")
            }
        }
    }

    private func beginImport() -> Bool {
        importLock.lock()
        defer { importLock.unlock() }
        guard !importing else { return false }
        importing = true
        return true
    }

    private func endImport() {
        importLock.lock()
        importing = false
        importLock.unlock()
    }

    private func fetchTimetable(username: String, password: String) async throws -> String {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = Self.timeout
        configuration.timeoutIntervalForResource = Self.timeout
        configuration.httpShouldSetCookies = true
        configuration.httpCookieAcceptPolicy = .always
        let session = URLSession(
            configuration: configuration,
            delegate: JwxtRedirectBlocker(),
            delegateQueue: nil
        )
        defer { session.invalidateAndCancel() }

        let landing = try await follow(
            "\(Self.jwBase)/sso/xiyoulogin",
            session: session
        )
        guard
            landing.url.host?.lowercased() == "auth.xupt.edu.cn",
            landing.url.path.hasPrefix("/esc-sso/login")
        else {
            throw JwxtImportFailure("统一身份认证页面异常，请稍后重试")
        }
        let loginPageURL = landing.url.absoluteString

        let policyResponse = try await request(
            "\(Self.authBase)/api/v3/auth/policy",
            method: "GET",
            headers: [
                "Accept": "application/json",
                "Referer": loginPageURL
            ],
            session: session
        )
        guard policyResponse.status == 200 else {
            throw JwxtImportFailure("获取登录配置失败")
        }
        let policy = try Self.parseJSONObject(policyResponse.body)
        guard
            let data = policy["data"] as? [String: Any],
            let parameters = data["param"] as? [String: Any],
            let publicKey = parameters["publicKey"] as? String,
            let publicKeyID = parameters["publicKeyId"] as? String
        else {
            throw JwxtImportFailure("教务系统返回数据异常，请稍后重试")
        }

        let encryptedPassword = try Self.encryptPassword(password, publicKeyBase64: publicKey)
        let dataField: [String: Any] = [
            "username": username,
            "password": encryptedPassword,
            "publicKeyId": publicKeyID
        ]
        let payload: [String: Any] = [
            "authType": "webLocalAuth",
            "dataField": dataField
        ]
        let loginBody: Data
        do {
            loginBody = try JSONSerialization.data(withJSONObject: payload)
        } catch {
            throw JwxtImportFailure("教务系统返回数据异常，请稍后重试")
        }

        let loginResponse = try await request(
            "\(Self.authBase)/api/v3/auth/doLogin",
            method: "POST",
            headers: [
                "Accept": "application/json, text/plain, */*",
                "Content-Type": "application/json;charset=UTF-8",
                "Origin": Self.authOrigin,
                "Referer": loginPageURL
            ],
            body: loginBody,
            session: session
        )
        guard loginResponse.status == 200 else {
            throw JwxtImportFailure("登录请求失败")
        }
        let login = try Self.parseJSONObject(loginResponse.body)
        guard Self.stringValue(login["code"]) == "0" else {
            throw JwxtImportFailure(
                Self.stringValue(login["msg"]).isEmpty
                    ? "登录失败，请检查学号和密码"
                    : Self.stringValue(login["msg"])
            )
        }
        guard
            let loginData = login["data"] as? [String: Any],
            let redirect = loginData["redirect"] as? String,
            !redirect.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else {
            throw JwxtImportFailure("登录未成功，请稍后重试")
        }

        let redirectURL = try Self.validatedURL(
            redirect,
            relativeTo: URL(string: Self.authOrigin)!
        )
        let authenticated = try await follow(redirectURL.absoluteString, session: session)
        guard
            authenticated.url.host?.lowercased() == "zfjw.xupt.edu.cn",
            authenticated.url.path.hasPrefix("/jwglxt/"),
            !authenticated.url.absoluteString.contains("login_slogin")
        else {
            throw JwxtImportFailure("登录未成功，请稍后重试")
        }

        let indexURL = "\(Self.jwBase)/jwglxt/kbcx/xskbcx_cxXskbcxIndex.html?gnmkdm=N2151"
        let pageResponse = try await request(
            indexURL,
            method: "GET",
            headers: ["Referer": authenticated.url.absoluteString],
            session: session
        )
        let pageHTML = pageResponse.status == 200
            ? String(data: pageResponse.body, encoding: .utf8) ?? ""
            : ""
        let semester = Self.currentSemesterFallback()
        let year = Self.selectedOption(in: pageHTML, selectID: "xnm") ?? semester.year
        let term = Self.selectedOption(in: pageHTML, selectID: "xqm") ?? semester.term

        let timetableURL = "\(Self.jwBase)/jwglxt/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151"
        let timetableBody = "xnm=\(year)&xqm=\(term)&kzlx=ck&xsdm=&kclbdm=&kclxdm="
        let timetableResponse = try await request(
            timetableURL,
            method: "POST",
            headers: [
                "Accept": "application/json, text/javascript, */*; q=0.01",
                "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
                "X-Requested-With": "XMLHttpRequest",
                "Origin": Self.jwBase,
                "Referer": indexURL
            ],
            body: Data(timetableBody.utf8),
            session: session
        )
        guard let timetable = String(data: timetableResponse.body, encoding: .utf8)?
            .trimmingCharacters(in: .whitespacesAndNewlines),
              timetableResponse.status == 200,
              !timetable.isEmpty,
              timetable != "null",
              timetable.hasPrefix("{")
        else {
            throw JwxtImportFailure("未获取到课表数据，请稍后重试")
        }
        return timetable
    }

    private func follow(_ rawURL: String, session: URLSession) async throws -> (url: URL, response: JwxtHTTPResponse) {
        var current = try Self.validatedURL(rawURL)
        for _ in 0..<15 {
            let response = try await request(current, method: "GET", session: session)
            if (300..<400).contains(response.status),
               let location = response.location?.trimmingCharacters(in: .whitespacesAndNewlines),
               !location.isEmpty {
                current = try Self.validatedURL(location, relativeTo: current)
                continue
            }
            return (current, response)
        }
        throw JwxtImportFailure("登录跳转次数过多")
    }

    private func request(
        _ rawURL: String,
        method: String,
        headers: [String: String] = [:],
        body: Data? = nil,
        session: URLSession
    ) async throws -> JwxtHTTPResponse {
        let url = try Self.validatedURL(rawURL)
        return try await request(url, method: method, headers: headers, body: body, session: session)
    }

    private func request(
        _ url: URL,
        method: String,
        headers: [String: String] = [:],
        body: Data? = nil,
        session: URLSession
    ) async throws -> JwxtHTTPResponse {
        var request = URLRequest(url: try Self.validatedURL(url.absoluteString))
        request.httpMethod = method
        request.timeoutInterval = Self.timeout
        request.setValue(
            "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.0 Mobile/15E148 Safari/604.1 ClassUp/1.5.0",
            forHTTPHeaderField: "User-Agent"
        )
        headers.forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
        request.httpBody = body

        let (data, response) = try await session.data(for: request)
        guard let httpResponse = response as? HTTPURLResponse else {
            throw JwxtImportFailure("教务系统响应异常，请稍后重试")
        }
        guard data.count <= Self.maxBodyBytes else {
            throw JwxtImportFailure("教务系统响应内容过大，请稍后重试")
        }
        return JwxtHTTPResponse(
            status: httpResponse.statusCode,
            body: data,
            location: httpResponse.value(forHTTPHeaderField: "Location")
        )
    }

    private static func validatedURL(_ rawURL: String, relativeTo baseURL: URL? = nil) throws -> URL {
        let trimmed = rawURL.trimmingCharacters(in: .whitespacesAndNewlines)
        guard
            !trimmed.isEmpty,
            let url = URL(string: trimmed, relativeTo: baseURL)?.absoluteURL,
            var components = URLComponents(url: url, resolvingAgainstBaseURL: false),
            let scheme = components.scheme?.lowercased(),
            let host = components.host?.lowercased(),
            ["http", "https"].contains(scheme),
            ["auth.xupt.edu.cn", "zfjw.xupt.edu.cn"].contains(host),
            components.user == nil,
            components.password == nil,
            components.port == nil
        else {
            throw JwxtImportFailure("已拦截非学校教务/认证站点跳转")
        }
        if scheme == "http" {
            components.scheme = "https"
        }
        guard let validated = components.url else {
            throw JwxtImportFailure("教务跳转地址异常")
        }
        return validated
    }

    private static func parseJSONObject(_ data: Data) throws -> [String: Any] {
        do {
            guard let object = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
                throw JwxtImportFailure("教务系统返回数据异常，请稍后重试")
            }
            return object
        } catch let failure as JwxtImportFailure {
            throw failure
        } catch {
            throw JwxtImportFailure("教务系统返回数据异常，请稍后重试")
        }
    }

    private static func stringValue(_ value: Any?) -> String {
        guard let value, !(value is NSNull) else { return "" }
        if let string = value as? String { return string.trimmingCharacters(in: .whitespacesAndNewlines) }
        if let number = value as? NSNumber { return number.stringValue }
        return ""
    }

    private static func selectedOption(in html: String, selectID: String) -> String? {
        let escapedID = NSRegularExpression.escapedPattern(for: selectID)
        let selectPattern = "<select[^>]*id\\s*=\\s*[\"']\(escapedID)[\"'][^>]*>([\\s\\S]*?)</select>"
        guard
            let selectRegex = try? NSRegularExpression(pattern: selectPattern, options: [.caseInsensitive]),
            let selectMatch = selectRegex.firstMatch(
                in: html,
                range: NSRange(html.startIndex..., in: html)
            ),
            let innerRange = Range(selectMatch.range(at: 1), in: html)
        else {
            return nil
        }

        let optionsHTML = String(html[innerRange])
        guard let optionRegex = try? NSRegularExpression(pattern: "<option\\b([^>]*)>", options: [.caseInsensitive]) else {
            return nil
        }
        let optionRange = NSRange(optionsHTML.startIndex..., in: optionsHTML)
        for option in optionRegex.matches(in: optionsHTML, range: optionRange) {
            guard let attributesRange = Range(option.range(at: 1), in: optionsHTML) else { continue }
            let attributes = String(optionsHTML[attributesRange])
            guard attributes.range(of: #"\bselected\b"#, options: [.regularExpression, .caseInsensitive]) != nil,
                  let valueRegex = try? NSRegularExpression(
                    pattern: #"\bvalue\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))"#,
                    options: [.caseInsensitive]
                  ),
                  let valueMatch = valueRegex.firstMatch(
                    in: attributes,
                    range: NSRange(attributes.startIndex..., in: attributes)
                  )
            else {
                continue
            }
            for group in 1...3 {
                if let range = Range(valueMatch.range(at: group), in: attributes) {
                    let value = String(attributes[range])
                    if !value.isEmpty { return value }
                }
            }
        }
        return nil
    }

    private static func currentSemesterFallback() -> (year: String, term: String) {
        let calendar = Calendar.current
        let year = calendar.component(.year, from: Date())
        let month = calendar.component(.month, from: Date())
        if month >= 8 { return (String(year), "3") }
        if month == 1 { return (String(year - 1), "3") }
        return (String(year - 1), "12")
    }

    private static func encryptPassword(_ password: String, publicKeyBase64: String) throws -> String {
        let compactKey = publicKeyBase64.filter { !$0.isWhitespace }
        guard let encodedKey = Data(base64Encoded: compactKey) else {
            throw JwxtImportFailure("教务系统返回数据异常，请稍后重试")
        }
        let rsaKey = try extractRSAPublicKey(from: encodedKey)
        let keySize = try rsaKeySizeInBits(rsaKey)
        let attributes: [CFString: Any] = [
            kSecAttrKeyType: kSecAttrKeyTypeRSA,
            kSecAttrKeyClass: kSecAttrKeyClassPublic,
            kSecAttrKeySizeInBits: keySize
        ]
        guard let key = SecKeyCreateWithData(rsaKey as CFData, attributes as CFDictionary, nil) else {
            throw JwxtImportFailure("登录加密失败，请稍后重试")
        }
        guard SecKeyIsAlgorithmSupported(key, .encrypt, .rsaEncryptionPKCS1) else {
            throw JwxtImportFailure("登录加密失败，请稍后重试")
        }

        guard let encrypted = SecKeyCreateEncryptedData(
            key,
            .rsaEncryptionPKCS1,
            Data(password.utf8) as CFData,
            nil
        ) else {
            throw JwxtImportFailure("登录加密失败，请稍后重试")
        }
        return (encrypted as Data).base64EncodedString()
    }

    private static func extractRSAPublicKey(from subjectPublicKeyInfo: Data) throws -> Data {
        let sequence = try readDERElement(subjectPublicKeyInfo, at: 0)
        guard sequence.tag == 0x30, sequence.nextOffset == subjectPublicKeyInfo.count else {
            throw JwxtImportFailure("教务系统返回数据异常，请稍后重试")
        }
        let algorithm = try readDERElement(subjectPublicKeyInfo, at: sequence.contentRange.lowerBound)
        let bitString = try readDERElement(subjectPublicKeyInfo, at: algorithm.nextOffset)
        guard
            algorithm.tag == 0x30,
            bitString.tag == 0x03,
            bitString.nextOffset == sequence.contentRange.upperBound,
            bitString.contentRange.count > 1,
            subjectPublicKeyInfo[bitString.contentRange.lowerBound] == 0
        else {
            throw JwxtImportFailure("教务系统返回数据异常，请稍后重试")
        }
        return subjectPublicKeyInfo.subdata(
            in: (bitString.contentRange.lowerBound + 1)..<bitString.contentRange.upperBound
        )
    }

    private static func rsaKeySizeInBits(_ key: Data) throws -> Int {
        let sequence = try readDERElement(key, at: 0)
        guard sequence.tag == 0x30, sequence.nextOffset == key.count else {
            throw JwxtImportFailure("教务系统返回数据异常，请稍后重试")
        }
        let modulus = try readDERElement(key, at: sequence.contentRange.lowerBound)
        let exponent = try readDERElement(key, at: modulus.nextOffset)
        guard
            modulus.tag == 0x02,
            exponent.tag == 0x02,
            exponent.nextOffset == sequence.contentRange.upperBound
        else {
            throw JwxtImportFailure("教务系统返回数据异常，请稍后重试")
        }
        let bytes = key.subdata(in: modulus.contentRange).drop(while: { $0 == 0 })
        guard let firstByte = bytes.first else {
            throw JwxtImportFailure("教务系统返回数据异常，请稍后重试")
        }
        return (bytes.count - 1) * 8 + (8 - firstByte.leadingZeroBitCount)
    }

    private static func readDERElement(_ data: Data, at offset: Int) throws -> (
        tag: UInt8,
        contentRange: Range<Int>,
        nextOffset: Int
    ) {
        guard offset >= 0, offset + 2 <= data.count else {
            throw JwxtImportFailure("教务系统返回数据异常，请稍后重试")
        }
        let tag = data[offset]
        let firstLength = Int(data[offset + 1])
        var contentOffset = offset + 2
        var length = 0
        if firstLength & 0x80 == 0 {
            length = firstLength
        } else {
            let lengthBytes = firstLength & 0x7f
            guard lengthBytes > 0, lengthBytes <= 4, contentOffset + lengthBytes <= data.count else {
                throw JwxtImportFailure("教务系统返回数据异常，请稍后重试")
            }
            for _ in 0..<lengthBytes {
                length = (length << 8) | Int(data[contentOffset])
                contentOffset += 1
            }
        }
        let endOffset = contentOffset + length
        guard length >= 0, endOffset <= data.count else {
            throw JwxtImportFailure("教务系统返回数据异常，请稍后重试")
        }
        return (tag, contentOffset..<endOffset, endOffset)
    }

    private static func isNetworkError(_ code: URLError.Code) -> Bool {
        [
            .notConnectedToInternet,
            .cannotFindHost,
            .cannotConnectToHost,
            .timedOut,
            .networkConnectionLost,
            .dnsLookupFailed,
            .secureConnectionFailed,
            .serverCertificateUntrusted
        ].contains(code)
    }
}
