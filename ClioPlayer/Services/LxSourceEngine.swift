import Foundation
import JavaScriptCore

final class LxSourceEngine {
    static let shared = LxSourceEngine()

    private let queue = DispatchQueue(label: "clio.lx.engine")
    private var context: JSContext?
    private var loadedScriptName: String = ""
    private var supportedSources: Set<String> = []
    private var pendingCallbacks: [String: JSValue] = [:]

    var scriptName: String { loadedScriptName }
    var isLoaded: Bool { context != nil && !supportedSources.isEmpty }

    func supports(provider: MusicProviderKind) -> Bool {
        let key = provider.lxSourceKey
        return !key.isEmpty && supportedSources.contains(key)
    }

    func loadSavedScriptIfPresent() {
        let url = scriptStorageURL()
        guard FileManager.default.fileExists(atPath: url.path),
              let code = try? String(contentsOf: url, encoding: .utf8) else { return }
        let name = UserDefaults.standard.string(forKey: "clio.lx.scriptName") ?? "已导入音源"
        _ = loadScript(code: code, name: name, persist: false)
    }

    @discardableResult
    func loadScript(code: String, name: String, persist: Bool = true) -> Bool {
        if persist {
            try? code.write(to: scriptStorageURL(), atomically: true, encoding: .utf8)
            UserDefaults.standard.set(name, forKey: "clio.lx.scriptName")
        }

        return queue.sync {
            let ctx = JSContext()
            ctx?.exceptionHandler = { _, exception in
                print("[LX JS Error]", exception?.toString() ?? "")
            }
            guard let ctx else { return false }

            installBridge(on: ctx)
            ctx.evaluateScript(code)

            if let info = ctx.objectForKeyedSubscript("__clioLxInitInfo"), !info.isUndefined {
                let sourcesObj = info.objectForKeyedSubscript("sources")
                if let dict = sourcesObj?.toDictionary() as? [String: Any] {
                    self.supportedSources = Set(dict.keys)
                }
            }
            if self.supportedSources.isEmpty {
                self.supportedSources = ["wy", "tx", "kw", "kg"]
            }
            self.context = ctx
            self.loadedScriptName = name
            return ctx.objectForKeyedSubscript("__clioRequestHandler")?.isObject == true
        }
    }

    func clearScript() {
        queue.sync {
            context = nil
            loadedScriptName = ""
            supportedSources = []
            try? FileManager.default.removeItem(at: scriptStorageURL())
            UserDefaults.standard.removeObject(forKey: "clio.lx.scriptName")
        }
    }

    func resolveStreamURL(song: Song, quality: StreamQuality) async -> String? {
        let sourceKey = song.provider.lxSourceKey
        guard !sourceKey.isEmpty else { return nil }

        return await withCheckedContinuation { continuation in
            queue.async { [weak self] in
                guard let self, let ctx = self.context else {
                    continuation.resume(returning: nil)
                    return
                }
                let cbId = UUID().uuidString
                var resumed = false
                let finish: (String?) -> Void = { value in
                    if !resumed {
                        resumed = true
                        continuation.resume(returning: value)
                    }
                }

                let resolveBlock: @convention(block) (JSValue) -> Void = { result in
                    let url = result.toString()
                    if let url, url.hasPrefix("http") {
                        finish(url)
                    } else {
                        finish(nil)
                    }
                }
                let rejectBlock: @convention(block) (JSValue) -> Void = { _ in
                    finish(nil)
                }

                ctx.setObject(resolveBlock, forKeyedSubscript: "__clioResolve_\(cbId)" as NSString)
                ctx.setObject(rejectBlock, forKeyedSubscript: "__clioReject_\(cbId)" as NSString)

                let musicInfo: [String: Any] = [
                    "name": song.title,
                    "singer": song.artist,
                    "albumName": song.album,
                    "interval": song.durationText,
                    "songmid": song.trackId,
                    "hash": song.trackId,
                    "id": song.trackId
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
                                __clioResolve_\(cbId)(typeof res === 'string' ? res : (res && res.url ? res.url : ''));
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
                    finish(nil)
                }

                DispatchQueue.global().asyncAfter(deadline: .now() + 8.0) {
                    finish(nil)
                }
            }
        }
    }

    private func installBridge(on ctx: JSContext) {
        let prelude = """
        var globalThis = this;
        var window = this;
        var self = this;
        var console = { log: function(){}, warn: function(){}, error: function(){} };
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
                    from: function(str) { return str; },
                    bufToString: function(buf) { return String(buf || ''); }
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
            var request = URLRequest(url: url, timeoutInterval: 10)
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

            URLSession.shared.dataTask(with: request) { data, response, error in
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
