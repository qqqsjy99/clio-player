import CryptoKit
import Foundation
import JavaScriptCore

final class LxSourceEngine {
    static let shared = LxSourceEngine()

    private let queue = DispatchQueue(label: "clio.lx.engine")
    private let httpSession: URLSession = {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 3.0
        cfg.timeoutIntervalForResource = 4.0
        cfg.httpMaximumConnectionsPerHost = 12
        return URLSession(configuration: cfg)
    }()
    private let logLock = NSLock()
    private var context: JSContext?
    private var loadedScriptName: String = ""
    private var loadedScriptVersion: String = ""
    private var supportedSources: Set<String> = []
    private var supportedQualities: [String: [String]] = [:]
    private var lastErrorMessage: String = ""
    private var logs: [String] = []
    private var timerWorkItems: [Int: DispatchWorkItem] = [:]
    private var timerSeq: Int = 0

    var scriptName: String { loadedScriptName }
    var scriptVersion: String { loadedScriptVersion }
    var isLoaded: Bool { context != nil && !loadedScriptName.isEmpty }
    var lastError: String { lastErrorMessage }

    func recordImportError(_ msg: String) {
        lastErrorMessage = msg
        appendLog("ERROR: \(msg)")
    }
    var supportedSourceList: [String] { Array(supportedSources).sorted() }

    func diagnosticLogs() -> [String] {
        logLock.lock()
        defer { logLock.unlock() }
        return logs
    }

    func clearLogs() {
        logLock.lock()
        logs.removeAll()
        logLock.unlock()
    }

    func appendLog(_ message: String) {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss"
        let line = "[\(formatter.string(from: Date()))] \(message)"
        logLock.lock()
        logs.insert(line, at: 0)
        if logs.count > 40 { logs = Array(logs.prefix(40)) }
        logLock.unlock()
    }

    func supports(provider: MusicProviderKind) -> Bool {
        let key = provider.lxSourceKey
        return isLoaded && !key.isEmpty && supportedSources.contains(key)
    }

    func supportedLxQualities(for provider: MusicProviderKind) -> [String] {
        let key = provider.lxSourceKey
        return supportedQualities[key] ?? []
    }

    func loadSavedScriptIfPresent() {
        let url = scriptStorageURL()
        if FileManager.default.fileExists(atPath: url.path),
           let code = try? String(contentsOf: url, encoding: .utf8),
           !code.isEmpty {
            let name = UserDefaults.standard.string(forKey: "clio.lx.scriptName") ?? "已导入音源"
            _ = loadScript(code: code, name: name, persist: false)
            return
        }

        // 若本地尚未导入自定义脚本，自动扫描 App 包内预置的 .js 音源脚本
        let bundledURL = Bundle.main.url(forResource: "preset_lx_source", withExtension: "js")
            ?? Bundle.main.urls(forResourcesWithExtension: "js", subdirectory: nil)?.first
        if let bundledURL,
           let code = try? String(contentsOf: bundledURL, encoding: .utf8),
           !code.isEmpty {
            let cleaned = code.hasPrefix("\u{FEFF}") ? String(code.dropFirst()) : code
            _ = loadScript(code: cleaned, name: "内置预置音源", persist: true)
        }
    }

    @discardableResult
    func loadScript(code: String, name: String, persist: Bool = true) -> Bool {
        if persist {
            try? code.write(to: scriptStorageURL(), atomically: true, encoding: .utf8)
            UserDefaults.standard.set(name, forKey: "clio.lx.scriptName")
        }

        let meta = parseScriptHeader(code: code, fallbackName: name)

        return queue.sync {
            cancelAllTimers()
            self.lastErrorMessage = ""
            self.supportedSources = []
            self.supportedQualities = [:]

            let ctx = JSContext()
            ctx?.exceptionHandler = { [weak self] _, exception in
                let msg = exception?.toString() ?? "Unknown JS error"
                self?.lastErrorMessage = msg
                self?.appendLog("JS异常: \(msg)")
            }
            guard let ctx else { return false }

            installBridge(on: ctx, meta: meta)
            ctx.evaluateScript(code)

            extractInitInfo(from: ctx)

            if self.supportedSources.isEmpty {
                self.supportedSources = ["wy", "tx", "kw", "kg"]
            }
            self.context = ctx
            self.loadedScriptName = meta.name
            self.loadedScriptVersion = meta.version

            let hasHandler = ctx.objectForKeyedSubscript("__clioRequestHandler")?.isObject == true
            if hasHandler {
                appendLog("音源加载成功: \(meta.name) (\(meta.version)) · 支持 \(supportedSources.sorted().joined(separator: ","))")
            } else {
                let err = lastErrorMessage.isEmpty ? "未注册 lx.on('request', ...) 处理器" : lastErrorMessage
                lastErrorMessage = err
                appendLog("音源加载失败: \(err)")
            }
            return hasHandler
        }
    }

    func clearScript() {
        queue.sync {
            cancelAllTimers()
            context = nil
            loadedScriptName = ""
            loadedScriptVersion = ""
            supportedSources = []
            supportedQualities = [:]
            lastErrorMessage = ""
            try? FileManager.default.removeItem(at: scriptStorageURL())
            UserDefaults.standard.removeObject(forKey: "clio.lx.scriptName")
            appendLog("已移除自定义 LX 音源")
        }
    }

    func resolveStreamURL(song: Song, quality: StreamQuality) async -> String? {
        let sourceKey = song.provider.lxSourceKey
        guard !sourceKey.isEmpty else { return nil }
        let start = Date()

        return await withCheckedContinuation { continuation in
            queue.async { [weak self] in
                guard let self, let ctx = self.context else {
                    continuation.resume(returning: nil)
                    return
                }
                // 脚本异步 send('inited') 时补读一次支持列表
                if self.supportedQualities.isEmpty {
                    self.extractInitInfo(from: ctx)
                }

                let cbId = UUID().uuidString.replacingOccurrences(of: "-", with: "")
                var resumed = false
                let finish: (String?, String?) -> Void = { value, reason in
                    if !resumed {
                        resumed = true
                        ctx.evaluateScript("delete globalThis.__clioResolve_\(cbId); delete globalThis.__clioReject_\(cbId);")
                        let ms = Int(Date().timeIntervalSince(start) * 1000)
                        if let value {
                            self.appendLog("LX成功 [\(sourceKey)/\(quality.lxQuality)] \(song.title) (\(ms)ms)")
                        } else {
                            self.appendLog("LX未命中 [\(sourceKey)/\(quality.lxQuality)] \(song.title) (\(ms)ms): \(reason ?? "空结果")")
                        }
                        continuation.resume(returning: value)
                    }
                }

                let resolveBlock: @convention(block) (JSValue) -> Void = { result in
                    let url = result.toString() ?? ""
                    if url.hasPrefix("http://") || url.hasPrefix("https://") {
                        finish(url, nil)
                    } else {
                        finish(nil, "返回非URL: \(url.prefix(40))")
                    }
                }
                let rejectBlock: @convention(block) (JSValue) -> Void = { err in
                    finish(nil, err.toString() ?? "reject")
                }

                ctx.setObject(resolveBlock, forKeyedSubscript: "__clioResolve_\(cbId)" as NSString)
                ctx.setObject(rejectBlock, forKeyedSubscript: "__clioReject_\(cbId)" as NSString)

                let musicInfo: [String: Any] = [
                    "name": song.title,
                    "singer": song.artist,
                    "albumName": song.album,
                    "interval": song.durationText,
                    "songmid": song.trackId,
                    "strMediaMid": song.trackId,
                    "copyrightId": song.trackId,
                    "hash": song.trackId,
                    "id": song.trackId,
                    "meta": [
                        "songId": song.trackId,
                        "albumName": song.album
                    ]
                ]
                if let jsonData = try? JSONSerialization.data(withJSONObject: musicInfo),
                   let jsonStr = String(data: jsonData, encoding: .utf8) {
                    let js = """
                    (function() {
                        try {
                            if (typeof globalThis.__clioRequestHandler !== 'function') {
                                __clioReject_\(cbId)('no handler');
                                return;
                            }
                            var p = globalThis.__clioRequestHandler({
                                source: '\(sourceKey)',
                                action: 'musicUrl',
                                info: {
                                    type: '\(quality.lxQuality)',
                                    musicInfo: \(jsonStr)
                                }
                            });
                            Promise.resolve(p).then(function(res) {
                                var out = (typeof res === 'string') ? res : (res && res.url ? res.url : '');
                                __clioResolve_\(cbId)(out);
                            }).catch(function(err) {
                                __clioReject_\(cbId)(String(err));
                            });
                        } catch (e) {
                            __clioReject_\(cbId)(String(e));
                        }
                    })();
                    """
                    ctx.evaluateScript(js)
                } else {
                    finish(nil, "序列化失败")
                }

                // 2.6 秒快速超时（在串行 queue 上执行，彻底杜绝并发竞态）
                self.queue.asyncAfter(deadline: .now() + 2.6) {
                    finish(nil, "2.6s超时")
                }
            }
        }
    }

    func testActiveSource() async -> (success: Bool, message: String) {
        guard isLoaded else {
            return (false, "尚未导入有效 LX 音源脚本")
        }
        let testSongs: [Song] = [
            Song(
                id: "netease:186016",
                trackId: "186016",
                title: "晴天",
                artist: "周杰伦",
                album: "叶惠美",
                durationMs: 269000,
                artworkURL: "",
                provider: .netease,
                localFileName: nil
            ),
            Song(
                id: "qq:0039MnYb0qxYhV",
                trackId: "0039MnYb0qxYhV",
                title: "晴天",
                artist: "周杰伦",
                album: "叶惠美",
                durationMs: 269000,
                artworkURL: "",
                provider: .qq,
                localFileName: nil
            )
        ]

        let start = Date()
        for song in testSongs {
            guard supports(provider: song.provider) else { continue }
            for q in [StreamQuality.exhigh, .standard, .lossless] {
                if let url = await resolveStreamURL(song: song, quality: q) {
                    let ms = Int(Date().timeIntervalSince(start) * 1000)
                    return (true, "解析成功（\(song.provider.displayName) · \(q.displayName)，耗时 \(ms)ms）\n\(url.prefix(64))…")
                }
            }
        }
        let recent = diagnosticLogs().prefix(2).joined(separator: "\n")
        return (false, "测试未能解析出音频地址（支持平台：\(supportedSourceList.joined(separator: ","))）\n\(recent)")
    }

    private func extractInitInfo(from ctx: JSContext) {
        guard let info = ctx.objectForKeyedSubscript("__clioLxInitInfo"), !info.isUndefined,
              let sourcesObj = info.objectForKeyedSubscript("sources"),
              let dict = sourcesObj.toDictionary() as? [String: Any] else { return }
        self.supportedSources = Set(dict.keys)
        var qMap: [String: [String]] = [:]
        for (k, v) in dict {
            if let srcDict = v as? [String: Any], let qs = srcDict["qualitys"] as? [String] {
                qMap[k] = qs
            }
        }
        self.supportedQualities = qMap
    }

    private func parseScriptHeader(code: String, fallbackName: String) -> (name: String, version: String, description: String, author: String) {
        func extract(_ tag: String) -> String? {
            let pattern = #"@\#(tag)\s+([^\r\n]+)"#
            guard let regex = try? NSRegularExpression(pattern: pattern),
                  let m = regex.firstMatch(in: code, range: NSRange(location: 0, length: min(code.utf16.count, 2000))),
                  let r = Range(m.range(at: 1), in: code) else { return nil }
            return String(code[r]).trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return (
            name: extract("name") ?? fallbackName,
            version: extract("version") ?? "1.0",
            description: extract("description") ?? "",
            author: extract("author") ?? ""
        )
    }

    private func cancelAllTimers() {
        for (_, item) in timerWorkItems { item.cancel() }
        timerWorkItems.removeAll()
    }

    private func installBridge(on ctx: JSContext, meta: (name: String, version: String, description: String, author: String)) {
        let logFn: @convention(block) (String) -> Void = { [weak self] msg in
            self?.appendLog("JS: \(msg)")
        }
        ctx.setObject(logFn, forKeyedSubscript: "__clioLog" as NSString)

        let setTimeoutFn: @convention(block) (JSValue, Double) -> Int = { [weak self] fn, delayMs in
            guard let self else { return 0 }
            self.timerSeq += 1
            let id = self.timerSeq
            let item = DispatchWorkItem { [weak self] in
                self?.timerWorkItems.removeValue(forKey: id)
                _ = fn.call(withArguments: [])
            }
            self.timerWorkItems[id] = item
            self.queue.asyncAfter(deadline: .now() + max(0, delayMs) / 1000.0, execute: item)
            return id
        }
        let clearTimeoutFn: @convention(block) (Int) -> Void = { [weak self] id in
            self?.timerWorkItems[id]?.cancel()
            self?.timerWorkItems.removeValue(forKey: id)
        }
        ctx.setObject(setTimeoutFn, forKeyedSubscript: "setTimeout" as NSString)
        ctx.setObject(clearTimeoutFn, forKeyedSubscript: "clearTimeout" as NSString)
        ctx.setObject(clearTimeoutFn, forKeyedSubscript: "clearInterval" as NSString)

        let md5Fn: @convention(block) (String) -> String = { input in
            let digest = Insecure.MD5.hash(data: Data(input.utf8))
            return digest.map { String(format: "%02x", $0) }.joined()
        }
        let base64EncodeFn: @convention(block) (String) -> String = { input in
            Data(input.utf8).base64EncodedString()
        }
        let base64DecodeFn: @convention(block) (String) -> String = { input in
            guard let d = Data(base64Encoded: input) else { return "" }
            return String(data: d, encoding: .utf8) ?? ""
        }
        let randomBytesFn: @convention(block) (Int) -> String = { count in
            let n = max(1, min(128, count))
            var bytes = [UInt8](repeating: 0, count: n)
            _ = SecRandomCopyBytes(kSecRandomDefault, n, &bytes)
            return bytes.map { String(format: "%02x", $0) }.joined()
        }
        ctx.setObject(md5Fn, forKeyedSubscript: "__clioMd5" as NSString)
        ctx.setObject(base64EncodeFn, forKeyedSubscript: "btoa" as NSString)
        ctx.setObject(base64DecodeFn, forKeyedSubscript: "atob" as NSString)
        ctx.setObject(randomBytesFn, forKeyedSubscript: "__clioRandomHex" as NSString)

        let safeName = meta.name.replacingOccurrences(of: "'", with: "\\'")
        let safeVer = meta.version.replacingOccurrences(of: "'", with: "\\'")
        let safeDesc = meta.description.replacingOccurrences(of: "'", with: "\\'")
        let safeAuthor = meta.author.replacingOccurrences(of: "'", with: "\\'")

        let prelude = """
        var globalThis = this;
        var window = this;
        var self = this;
        var console = {
            log: function(){ __clioLog(Array.prototype.slice.call(arguments).join(' ')); },
            warn: function(){ __clioLog('[W] ' + Array.prototype.slice.call(arguments).join(' ')); },
            error: function(){ __clioLog('[E] ' + Array.prototype.slice.call(arguments).join(' ')); }
        };
        var __clioRequestHandler = null;
        var __clioLxInitInfo = null;
        var __clioHttpCallbacks = {};
        var __clioHttpSeq = 0;
        function __clioCompleteHttp(id, err, resp, body) {
            var cb = __clioHttpCallbacks[id];
            delete __clioHttpCallbacks[id];
            if (cb) cb(err, resp, body);
        }
        var lx = {
            version: '2.0.0',
            env: 'mobile',
            currentScriptInfo: {
                name: '\(safeName)',
                version: '\(safeVer)',
                description: '\(safeDesc)',
                author: '\(safeAuthor)',
                homepage: ''
            },
            EVENT_NAMES: {
                request: 'request',
                inited: 'inited',
                updateAlert: 'updateAlert'
            },
            on: function(eventName, handler) {
                if (eventName === 'request') __clioRequestHandler = handler;
            },
            send: function(eventName, data) {
                if (eventName === 'inited') __clioLxInitInfo = data;
                return Promise.resolve();
            },
            request: function(url, options, callback) {
                var id = String(++__clioHttpSeq);
                __clioHttpCallbacks[id] = callback;
                __clioNativeHttp(id, url, options || {});
                return function() { delete __clioHttpCallbacks[id]; };
            },
            utils: {
                buffer: {
                    from: function(str, enc) {
                        if (enc === 'base64') return atob(String(str || ''));
                        return String(str || '');
                    },
                    bufToString: function(buf, enc) {
                        if (enc === 'base64') return btoa(String(buf || ''));
                        return String(buf || '');
                    }
                },
                crypto: {
                    md5: function(str) { return __clioMd5(String(str || '')); },
                    randomBytes: function(size) { return __clioRandomHex(size || 16); }
                }
            }
        };
        """
        ctx.evaluateScript(prelude)

        let nativeHttp: @convention(block) (String, String, JSValue) -> Void = { [weak self, weak ctx] id, urlStr, options in
            guard let self, let ctx else { return }
            guard let url = URL(string: urlStr) else {
                self.queue.async {
                    ctx.evaluateScript("__clioCompleteHttp('\(id)', 'invalid url', null, null);")
                }
                return
            }
            var request = URLRequest(url: url, timeoutInterval: 3.0)
            let opts = options.toDictionary() as? [String: Any] ?? [:]
            request.httpMethod = (opts["method"] as? String ?? "GET").uppercased()
            if let headers = opts["headers"] as? [String: Any] {
                for (k, v) in headers {
                    request.setValue("\(v)", forHTTPHeaderField: k)
                }
            }
            if let body = opts["body"] as? String {
                request.httpBody = body.data(using: .utf8)
            } else if let bodyObj = opts["body"] as? [String: Any],
                      let data = try? JSONSerialization.data(withJSONObject: bodyObj) {
                request.httpBody = data
                if request.value(forHTTPHeaderField: "Content-Type") == nil {
                    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
                }
            }

            self.httpSession.dataTask(with: request) { data, response, error in
                self.queue.async {
                    if let error {
                        let msg = error.localizedDescription.replacingOccurrences(of: "'", with: "\\'")
                        ctx.evaluateScript("__clioCompleteHttp('\(id)', '\(msg)', null, null);")
                        return
                    }
                    let httpResp = response as? HTTPURLResponse
                    let statusCode = httpResp?.statusCode ?? 200
                    let rawBody = data.flatMap { String(data: $0, encoding: .utf8) } ?? ""
                    let parsedBody: Any = (try? JSONSerialization.jsonObject(with: data ?? Data())) ?? rawBody
                    let respObj: [String: Any] = [
                        "statusCode": statusCode,
                        "headers": httpResp?.allHeaderFields ?? [:],
                        "body": parsedBody
                    ]
                    if let respData = try? JSONSerialization.data(withJSONObject: respObj),
                       let respJson = String(data: respData, encoding: .utf8) {
                        ctx.evaluateScript("var __r = \(respJson); __clioCompleteHttp('\(id)', null, __r, __r.body);")
                    } else {
                        ctx.evaluateScript("__clioCompleteHttp('\(id)', null, {statusCode:\(statusCode)}, '');")
                    }
                }
            }.resume()
        }
        ctx.setObject(nativeHttp, forKeyedSubscript: "__clioNativeHttp" as NSString)
    }

    private func scriptStorageURL() -> URL {
        let dir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        return dir.appendingPathComponent("clio_lx_source.js")
    }
}
